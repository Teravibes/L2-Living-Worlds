/* ============================================================
 * UI build
 * ============================================================ */
function buildTabs(){
  const tabs = document.getElementById("tabs");
  const panels = document.getElementById("panels");
  tabs.innerHTML = ""; panels.innerHTML = "";

  // Sidebar: one group per area. Settings pages only appear when their file was found.
  navItems().forEach(g => {
    const box = document.createElement("div");
    box.className = "nav-group";
    if (g.group) box.innerHTML = "<h4>" + escapeHtml(g.group) + "</h4>";
    g.items.forEach(it => {
      const t = document.createElement("button");
      t.type = "button"; t.className = "tab"; t.dataset.tab = it.id;
      t.innerHTML = navIcon(it.icon) + '<span class="lbl">' + escapeHtml(it.nav) + '</span><span class="dot" title="Unsaved changes"></span>';
      t.onclick = () => openTab(it.id);
      box.appendChild(t);
    });
    tabs.appendChild(box);
  });
  tabs.appendChild(navFooter());

  panels.appendChild(ovBuildPanel());
  PANELS.filter(p => state.files[p.file]).forEach(p => panels.appendChild(buildCuratedPanel(p)));
  if (!state.files[LP_MODULE_FILE]) panels.appendChild(lpMissingPanel());

  // The data tabs read game/data, not the config folder, so they are offered even when no .ini panel
  // applies. Each one loads lazily the first time it is opened.
  panels.appendChild(psBuildPanel());
  panels.appendChild(bcBuildPanel());
  const gp = document.createElement("section");
  gp.className = "panel"; gp.dataset.panel = "__fpc";
  gp.innerHTML = '<div id="fpcRoot"></div>';
  panels.appendChild(gp);
  // Living Population monitor: a read-only view of the bot-simulation snapshot the living-population
  // module writes (log/LivingPopulation.json under the game folder).
  panels.appendChild(lpBuildPanel());
  panels.appendChild(buildRawPanel());

  openTab(state.activeTab || "__ov");
  psRender();
}

