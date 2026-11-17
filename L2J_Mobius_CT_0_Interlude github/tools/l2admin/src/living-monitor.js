/* ============================================================
 * Living Population monitor (read-only)
 * ------------------------------------------------------------
 * Renders the JSON snapshot the living-population module writes. It never edits anything: it reads
 * game/log/LivingPopulation.json from the same picked folder as the other tabs, or a file you pick, and
 * shows a world map of where the bots are, the population totals, per-race and per-level-band counts, and the
 * per-bot list. The map and the list share one set of filters. Clicking a bot opens its full state and its recent
 * decisions (why it restocked, upgraded, went hot, and so on). It is safe when the module is off or has not
 * written a snapshot yet: it just says so.
 * ============================================================ */
const lpState = { source: null, timer: null, data: null, selected: null, cluster: null, rank: "level", side: "bot", sort: "level", clan: null, clanSort: "level",
  logDir: null, picked: new Set(), removing: new Set(), view: "map", market: null, marketNote: "", mTown: "", mSpan: "day" };
// World coordinates covered by tools/l2admin/world-map.png (the same calibration the Population tab uses).
const LP_WORLD = { x1: -134971, y1: -256040, x2: 230737, y2: 258432 };
// Map colours per bot state. "hunt" includes resting in the field; "town" covers bots in town, AFK in town, or on
// the road to or from it; "dead" is a bot recovering in town after a death.
const LP_CATS = {
  hot:  { label: "Live (near a player)", color: "#e0533d" },
  hunt: { label: "Hunting or resting",   color: "#6ea8fe" },
  town: { label: "Town or travelling",   color: "#e8c24a" },
  dead: { label: "Recovering from death", color: "#a7a9ac" }
};
// Interlude class names by class id (the PlayerClass enum), so the monitor shows names instead of numbers.
const LP_CLASS_NAMES = {0:"Fighter", 1:"Warrior", 2:"Gladiator", 3:"Warlord", 4:"Knight", 5:"Paladin", 6:"Dark Avenger", 7:"Rogue", 8:"Treasure Hunter", 9:"Hawkeye", 10:"Mage", 11:"Wizard", 12:"Sorcerer", 13:"Necromancer", 14:"Warlock", 15:"Cleric", 16:"Bishop", 17:"Prophet", 18:"Elven Fighter", 19:"Elven Knight", 20:"Temple Knight", 21:"Swordsinger", 22:"Elven Scout", 23:"Plains Walker", 24:"Silver Ranger", 25:"Elven Mage", 26:"Elven Wizard", 27:"Spellsinger", 28:"Elemental Summoner", 29:"Oracle", 30:"Elder", 31:"Dark Fighter", 32:"Palus Knight", 33:"Shillien Knight", 34:"Bladedancer", 35:"Assassin", 36:"Abyss Walker", 37:"Phantom Ranger", 38:"Dark Mage", 39:"Dark Wizard", 40:"Spellhowler", 41:"Phantom Summoner", 42:"Shillien Oracle", 43:"Shillien Elder", 44:"Orc Fighter", 45:"Orc Raider", 46:"Destroyer", 47:"Orc Monk", 48:"Tyrant", 49:"Orc Mage", 50:"Orc Shaman", 51:"Overlord", 52:"Warcryer", 53:"Dwarven Fighter", 54:"Scavenger", 55:"Bounty Hunter", 56:"Artisan", 57:"Warsmith", 88:"Duelist", 89:"Dreadnought", 90:"Phoenix Knight", 91:"Hell Knight", 92:"Sagittarius", 93:"Adventurer", 94:"Archmage", 95:"Soultaker", 96:"Arcana Lord", 97:"Cardinal", 98:"Hierophant", 99:"Eva Templar", 100:"Sword Muse", 101:"Wind Rider", 102:"Moonlight Sentinel", 103:"Mystic Muse", 104:"Elemental Master", 105:"Eva Saint", 106:"Shillien Templar", 107:"Spectral Dancer", 108:"Ghost Hunter", 109:"Ghost Sentinel", 110:"Storm Screamer", 111:"Spectral Master", 112:"Shillien Saint", 113:"Titan", 114:"Grand Khavatari", 115:"Dominator", 116:"Doomcryer", 117:"Fortune Seeker", 118:"Maestro"};
function lpClassName(id){ const n = LP_CLASS_NAMES[Number(id)]; return n ? n : "class " + id; }
const LP_TOWN_ACTIVITIES = ["in_town", "afk", "walking_to_town", "escaping", "to_zone"];
// Plain words for the activity codes the module writes.
const LP_ACTIVITY_WORDS = {
  hunting: "Hunting", resting: "Resting in the field", in_town: "In town", afk: "AFK in town",
  walking_to_town: "Walking to town", escaping: "Casting Scroll of Escape", to_zone: "Heading to a hunting ground",
  dead: "Recovering from a death", mammon: "Walking to the Blacksmith of Mammon"
};
function lpCat(b){
  if (b.hot) return "hot";
  if (String(b.activity) === "dead") return "dead";
  return LP_TOWN_ACTIVITIES.indexOf(String(b.activity)) >= 0 ? "town" : "hunt";
}
function lpActivity(b){ const a = String(b.activity || "hunting"); return LP_ACTIVITY_WORDS[a] || a.replace(/_/g, " "); }
// "1060:40,1061:80" as " (Lesser 40, Healing 80)": the potions a bot holds of each kind.
function lpPotionKinds(text) {
  if (!text) return "";
  const names = { "1060": "Lesser", "1061": "Healing", "1539": "Greater" };
  const parts = String(text).split(",").map(p => p.split(":")).filter(p => p.length === 2).map(p => (names[p[0]] || ("item " + p[0])) + " " + lpNum(p[1]));
  return parts.length > 1 ? " (" + parts.join(", ") + ")" : (parts.length === 1 ? " " + parts[0].split(" ")[0] : "");
}
function lpNum(v){ return (v == null || v === "") ? "-" : (typeof v === "number" ? v.toLocaleString() : String(v)); }
// The tab is a full-screen observer: a large map with a side panel (bot card, roster, rankings, overview).
function lpBuildPanel(){
  const sec = document.createElement("section");
  sec.className = "panel"; sec.dataset.panel = "__lp";
  sec.innerHTML =
    '<div id="lpRoot">' +
      '<div class="lp-bar">' +
        '<div class="lp-title"><strong>Living Population</strong><span id="lpStatus" class="lp-status"></span></div>' +
        lpSwitchHtml("__lp") +
        '<div id="lpStats" class="lp-stats"></div>' +
        '<div class="lp-actions">' +
          '<div id="lpView" class="lp-seg lp-view" role="group" aria-label="Monitor view"><button data-lp-view="map" class="active">Map</button><button data-lp-view="market">Market</button></div>' +
          '<label class="lp-live" title="Reload the snapshot every 5 seconds"><input type="checkbox" id="lpAuto" checked><span>Live</span></label>' +
          '<button id="lpReload" class="btn btn-ghost lp-btn">Reload</button>' +
          '<button id="lpPick" class="btn btn-ghost lp-btn">Load file</button>' +
        '</div>' +
      '</div>' +
      '<div id="lpFilters" class="lp-filters">' +
        '<label class="lp-search"><input id="lpFName" type="search" placeholder="Find a bot by name" autocomplete="off"></label>' +
        '<label>State <select id="lpFState">' +
          '<option value="all">All</option><option value="hot">Live (near a player)</option><option value="hunt">Hunting or resting</option><option value="town">Town or travelling</option><option value="dead">Recovering from death</option>' +
        '</select></label>' +
        '<label>Level <input id="lpFMin" type="number" min="1" max="80" placeholder="1"><span class="muted">to</span><input id="lpFMax" type="number" min="1" max="80" placeholder="80"></label>' +
        '<label>Race <select id="lpFRace"><option value="all">All races</option></select></label>' +
        '<label>Class <select id="lpFClass"><option value="all">All classes</option></select></label>' +
        '<button id="lpFReset" class="btn btn-ghost lp-btn">Clear filters</button>' +
      '</div>' +
      '<div class="lp-main">' +
        '<div id="lpMapWrap" class="lp-map">' +
          '<canvas id="lpMap"></canvas>' +
          '<div class="lp-zoom">' +
            '<button id="lpZoomIn" title="Zoom in">+</button>' +
            '<button id="lpZoomOut" title="Zoom out">&#8722;</button>' +
            '<button id="lpFitBots" title="Fit the shown bots">Fit</button>' +
            '<button id="lpFitWorld" title="Show the whole world">World</button>' +
          '</div>' +
          '<div id="lpLegend" class="lp-legend"></div>' +
          '<div id="lpTip" class="lp-tip"></div>' +
          '<div id="lpMapNote" class="lp-hint">Click a circle to list its bots. Drag to pan, scroll to zoom.</div>' +
        '</div>' +
        '<aside class="lp-side">' +
          '<div id="lpSideTabs" class="lp-side-tabs">' +
            '<button data-lp-side="bot">Bot</button>' +
            '<button data-lp-side="roster">Roster <b id="lpRosterCount">0</b></button>' +
            '<button data-lp-side="rank">Rankings</button>' +
            '<button data-lp-side="clans">Clans <b id="lpClanCount">0</b></button>' +
            '<button data-lp-side="overview">Overview</button>' +
          '</div>' +
          '<div id="lpSide" class="lp-side-body"></div>' +
        '</aside>' +
      '</div>' +
      '<div id="lpMarket" class="lp-market" hidden></div>' +
    '</div>';
  return sec;
}
function lpRender(){
  const reload = document.getElementById("lpReload");
  const pick = document.getElementById("lpPick");
  const auto = document.getElementById("lpAuto");
  if (reload && !reload._wired){ reload._wired = true; reload.onclick = () => lpReloadFromFolder(); }
  if (pick && !pick._wired){ pick._wired = true; pick.onclick = () => lpPickFile(); }
  if (auto && !auto._wired){
    auto._wired = true;
    auto.onchange = () => {
      if (lpState.timer){ clearInterval(lpState.timer); lpState.timer = null; }
      if (auto.checked){ lpState.timer = setInterval(() => lpRefresh(), 5000); }
      auto.parentElement.classList.toggle("on", auto.checked);
    };
    auto.onchange(); // Live is on from the start
  }
  const tabs = document.getElementById("lpSideTabs");
  if (tabs && !tabs._wired){
    tabs._wired = true;
    tabs.onclick = ev => { const b = ev.target.closest("button[data-lp-side]"); if (b){ lpState.side = b.dataset.lpSide; lpRenderSide(); } };
  }
  const view = document.getElementById("lpView");
  if (view && !view._wired){
    view._wired = true;
    view.onclick = ev => { const b = ev.target.closest("button[data-lp-view]"); if (b) lpSetView(b.dataset.lpView); };
  }
  if (!window._lpResizeWired){ window._lpResizeWired = true; window.addEventListener("resize", lpFitHeight); }
  lpWireFilters();
  lpMapInit();
  lpFitHeight();
  lpRenderSide();
  lpReloadFromFolder();
}
// Fill the window below the page header: the observer is as tall as the screen allows.
function lpFitHeight(){
  const root = document.getElementById("lpRoot");
  if (!root || !root.offsetParent) return;
  const top = root.getBoundingClientRect().top + window.scrollY;
  root.style.height = Math.max(560, window.innerHeight - top - 10) + "px";
  lpMapDraw();
}
// Try the remembered game folder first, so the common case needs no file pick.
async function lpReloadFromFolder(){
  if (!("showDirectoryPicker" in window) || !rememberedDir){
    lpSetStatus("Open your game folder (top of the page), or use Load file.", true);
    return;
  }
  const candidates = [["log","LivingPopulation.json"], ["game","log","LivingPopulation.json"], ["LivingPopulation.json"]];
  for (const hop of candidates){
    try{
      let d = rememberedDir;
      for (let i = 0; i < hop.length - 1; i++) d = await d.getDirectoryHandle(hop[i]);
      const fh = await d.getFileHandle(hop[hop.length - 1]);
      lpState.source = { kind:"handle", handle: fh };
      lpState.logDir = d;
      await lpRenderFromHandle(fh);
      return;
    }catch(_){}
  }
  lpSetStatus("No snapshot found under the game folder yet. Enable the module and let it run, or use Load file.", true);
}
async function lpPickFile(){
  if (!("showOpenFilePicker" in window)){ lpSetStatus("File picking is not available in this browser.", true); return; }
  try{
    const [fh] = await window.showOpenFilePicker({ id:"l2admin-lp", types:[{ description:"Snapshot JSON", accept:{ "application/json":[".json"] } }] });
    lpState.source = { kind:"handle", handle: fh };
    lpState.logDir = null; // a picked file gives no folder to write requests into
    await lpRenderFromHandle(fh);
  }catch(err){ if (err && err.name === "AbortError") return; lpSetStatus("Could not read that file.", true); }
}
async function lpRefresh(){
  if (lpState.source && lpState.source.kind === "handle"){ await lpRenderFromHandle(lpState.source.handle); }
  else { await lpReloadFromFolder(); }
}
async function lpRenderFromHandle(fh){
  try{
    const text = await (await fh.getFile()).text();
    lpRenderData(JSON.parse(text));
  }catch(err){
    lpSetStatus("Snapshot could not be read or parsed.", true);
  }
  await lpLoadMarket();
  lpCheckGive();
}
function lpSetStatus(msg, warn){
  const el = document.getElementById("lpStatus");
  if (el){ el.textContent = msg || ""; el.classList.toggle("warn", !!warn); }
}
function lpBots(){ return Array.isArray(lpState.data && lpState.data.bots) ? lpState.data.bots : []; }
// ---- filters (shared by the map, the roster and the rankings) ----
function lpWireFilters(){
  const root = document.getElementById("lpFilters");
  if (!root || root._wired) return;
  root._wired = true;
  ["lpFState","lpFMin","lpFMax","lpFRace","lpFClass","lpFName"].forEach(id => {
    const el = document.getElementById(id);
    if (el) el.addEventListener("input", () => { lpState.cluster = null; lpRenderView(); });
  });
  document.getElementById("lpFReset").onclick = () => {
    document.getElementById("lpFState").value = "all";
    document.getElementById("lpFMin").value = "";
    document.getElementById("lpFMax").value = "";
    document.getElementById("lpFRace").value = "all";
    document.getElementById("lpFClass").value = "all";
    document.getElementById("lpFName").value = "";
    lpState.cluster = null;
    lpRenderView();
  };
}
function lpFilterValues(){
  const v = id => { const el = document.getElementById(id); return el ? el.value : ""; };
  return {
    state: v("lpFState") || "all",
    min: parseInt(v("lpFMin"), 10),
    max: parseInt(v("lpFMax"), 10),
    race: v("lpFRace") || "all",
    cls: v("lpFClass") || "all",
    name: v("lpFName").trim().toLowerCase()
  };
}
function lpFiltered(){
  const f = lpFilterValues();
  return lpBots().filter(b => {
    if (f.state !== "all" && lpCat(b) !== f.state) return false;
    if (!isNaN(f.min) && Number(b.level) < f.min) return false;
    if (!isNaN(f.max) && Number(b.level) > f.max) return false;
    if (f.race !== "all" && String(b.race) !== f.race) return false;
    if (f.cls !== "all" && String(b.classId) !== f.cls) return false;
    if (f.name && String(b.name || "").toLowerCase().indexOf(f.name) < 0) return false;
    return true;
  });
}
function lpFillRaceOptions(){
  const sel = document.getElementById("lpFRace");
  if (!sel) return;
  const races = Array.from(new Set(lpBots().map(b => String(b.race)).filter(r => r && r !== "null"))).sort();
  const have = Array.from(sel.options).slice(1).map(o => o.value);
  if (have.join("|") === races.join("|")) return;
  const current = sel.value;
  sel.innerHTML = '<option value="all">All races</option>' + races.map(r => '<option value="' + escapeHtml(r) + '">' + escapeHtml(r) + '</option>').join('');
  sel.value = races.indexOf(current) >= 0 ? current : "all";
}
function lpFillClassOptions(){
  const sel = document.getElementById("lpFClass");
  if (!sel) return;
  const ids = Array.from(new Set(lpBots().map(b => String(b.classId)).filter(c => c && c !== "null" && c !== "undefined")))
    .sort((a, b) => lpClassName(a).localeCompare(lpClassName(b)));
  const have = Array.from(sel.options).slice(1).map(o => o.value);
  if (have.join("|") === ids.join("|")) return;
  const current = sel.value;
  sel.innerHTML = '<option value="all">All classes</option>' + ids.map(c => '<option value="' + escapeHtml(c) + '">' + escapeHtml(lpClassName(c)) + '</option>').join('');
  sel.value = ids.indexOf(current) >= 0 ? current : "all";
}
function lpRenderData(data){
  lpState.data = data;
  const ids = new Set((Array.isArray(data && data.bots) ? data.bots : []).map(b => String(b.id)));
  [...lpState.removing].forEach(id => { if (!ids.has(id)) lpState.removing.delete(id); });
  [...lpState.picked].forEach(id => { if (!ids.has(id)) lpState.picked.delete(id); });
  const when = data && data.generatedAt ? new Date(Number(data.generatedAt)).toLocaleTimeString() : "unknown";
  lpSetStatus("Snapshot " + when, false);
  lpFillRaceOptions();
  lpFillClassOptions();
  if (!lpMap.fitted && lpBots().length){ lpFitHeight(); lpMapFitBots(); lpMap.fitted = true; }
  lpRenderView();
}
function lpSelect(id){
  lpState.selected = (id == null) ? null : String(id);
  lpState.side = "bot";
  lpRenderView();
}
// Redraw everything that depends on the data or the filters: header counts, map and side panel.
function lpRenderView(){
  const all = lpBots();
  const shown = lpFiltered();
  const counts = { hot: 0, hunt: 0, town: 0, dead: 0 };
  all.forEach(b => counts[lpCat(b)]++);
  const data = lpState.data || {};
  const stats = document.getElementById("lpStats");
  if (stats){
    stats.innerHTML =
      '<span class="lp-stat lp-stat-total"><b>' + lpNum(data.total != null ? data.total : all.length) + '</b> bots</span>' +
      Object.keys(LP_CATS).map(k => '<span class="lp-stat" title="' + escapeHtml(LP_CATS[k].label) + '"><i style="background:' + LP_CATS[k].color + '"></i><b>' + lpNum(counts[k]) + '</b> ' + escapeHtml(LP_CATS[k].label.split(" (")[0].toLowerCase()) + '</span>').join('') +
      (data.directorTarget ? '<span class="lp-stat" title="The level the population director is steering bots toward">target Lv <b>' + escapeHtml(String(data.directorTarget)) + '</b></span>' : '');
  }
  const cc = document.getElementById("lpClanCount");
  if (cc) cc.textContent = String(Array.isArray(data.clans) ? data.clans.length : 0);
  const rc = document.getElementById("lpRosterCount");
  if (rc) rc.textContent = lpState.cluster ? String(lpState.cluster.length) : String(shown.length);
  lpMapDraw();
  lpRenderSide();
}
// ---- side panel ----
function lpRenderSide(){
  const el = document.getElementById("lpSide");
  if (!el) return;
  document.querySelectorAll("#lpSideTabs button").forEach(b => b.classList.toggle("active", b.dataset.lpSide === lpState.side));
  const byId = {};
  lpBots().forEach(b => byId[String(b.id)] = b);
  const keep = el.scrollTop;
  if (lpState.side === "roster") el.innerHTML = lpRosterHtml(byId);
  else if (lpState.side === "rank") el.innerHTML = lpRankingsHtml(lpFiltered());
  else if (lpState.side === "overview") el.innerHTML = lpOverviewHtml(lpFiltered());
  else if (lpState.side === "clans") el.innerHTML = lpClansHtml();
  else el.innerHTML = lpDetailHtml(byId[String(lpState.selected)]);
  if (lpState._sideWas === lpState.side + ":" + lpState.selected) el.scrollTop = keep;
  lpState._sideWas = lpState.side + ":" + lpState.selected;
  el.onclick = ev => {
    const t = ev.target;
    const pick = t.closest("input[data-lp-pick]");
    if (pick){ if (pick.checked) lpState.picked.add(pick.dataset.lpPick); else lpState.picked.delete(pick.dataset.lpPick); lpRenderSide(); return; }
    if (t.closest("#lpPickShown")){ (lpState.cluster || lpFiltered().map(b => String(b.id))).forEach(id => lpState.picked.add(String(id))); lpRenderSide(); return; }
    if (t.closest("#lpClearPicked")){ lpState.picked.clear(); lpRenderSide(); return; }
    if (t.closest("#lpDeletePicked")){ lpConfirmRemove([...lpState.picked].map(id => byId[id]).filter(Boolean)); return; }
    if (t.closest("#lpGiveItem")){ lpOpenGive(byId[String(lpState.selected)]); return; }
    if (t.closest("#lpDeleteBot")){ const b = byId[String(lpState.selected)]; if (b) lpConfirmRemove([b]); return; }
    if (t.closest("#lpReduceGo")){ lpConfirmReduce(); return; }
    if (t.closest("#lpResetGo")){ lpConfirmReset(); return; }
    const rank = t.closest("button[data-lp-rank]");
    if (rank){ lpState.rank = rank.dataset.lpRank; lpRenderSide(); return; }
    const sort = t.closest("button[data-lp-sort]");
    if (sort){ lpState.sort = sort.dataset.lpSort; lpRenderSide(); return; }
    if (t.closest("#lpClusterClose")){ lpState.cluster = null; lpRenderView(); return; }
    if (t.closest("#lpShowOnMap")){ const b = byId[String(lpState.selected)]; if (b) lpMapFocus(b); return; }
    if (t.closest("#lpBackToRoster")){ lpState.side = "roster"; lpRenderSide(); return; }
    if (t.closest("#lpBackToClans")){ lpState.clan = null; lpRenderSide(); return; }
    const clanSort = t.closest("button[data-lp-clansort]");
    if (clanSort){ lpState.clanSort = clanSort.dataset.lpClansort; lpRenderSide(); return; }
    const clanRow = t.closest("[data-lp-clan]");
    if (clanRow){ lpState.clan = clanRow.dataset.lpClan; lpState.side = "clans"; lpRenderSide(); return; }
    const row = t.closest("[data-lp-bot]");
    if (row) lpSelect(row.dataset.lpBot);
  };
}
function lpDot(b){ return '<i class="lp-dot" style="background:' + LP_CATS[lpCat(b)].color + '"></i>'; }
function lpWhere(b){
  if (b.town) return b.town;
  if (b.zone) return b.zone;
  return b.region != null ? b.region : "";
}
const LP_SORTS = {
  level: { label: "Level", cmp: (a, b) => (Number(b.level) - Number(a.level)) || String(a.name).localeCompare(String(b.name)) },
  name:  { label: "Name",  cmp: (a, b) => String(a.name).localeCompare(String(b.name)) },
  adena: { label: "Adena", cmp: (a, b) => (Number(b.adena) || 0) - (Number(a.adena) || 0) },
  kills: { label: "Kills", cmp: (a, b) => (Number(b.kills) || 0) - (Number(a.kills) || 0) }
};
const LP_ROSTER_LIMIT = 400;
function lpRosterHtml(byId){
  const list = lpState.cluster ? lpState.cluster.map(id => byId[id]).filter(Boolean) : lpFiltered();
  const sort = LP_SORTS[lpState.sort] || LP_SORTS.level;
  const rows = list.slice().sort(sort.cmp);
  const head = lpState.cluster
    ? '<div class="lp-chip-row"><span class="lp-chip">' + rows.length + (rows.length === 1 ? ' bot' : ' bots') + ' in this circle <button id="lpClusterClose" title="Show all bots">&#215;</button></span></div>'
    : '';
  const sorts = '<div class="lp-seg">' + Object.keys(LP_SORTS).map(k => '<button data-lp-sort="' + k + '"' + (k === lpState.sort ? ' class="active"' : '') + '>' + LP_SORTS[k].label + '</button>').join('') + '</div>';
  if (!rows.length) return head + sorts + '<div class="lp-empty">' + (lpBots().length ? 'No bots match the filters.' : 'No snapshot loaded yet.') + '</div>';
  const shown = rows.slice(0, LP_ROSTER_LIMIT);
  const picked = lpState.picked.size;
  const pickBar = '<div class="lp-picked-bar">' +
    (picked ? '<span>' + picked + ' selected</span><button id="lpDeletePicked" class="btn btn-ghost lp-btn lp-danger">Delete selected</button><button id="lpClearPicked" class="btn btn-ghost lp-btn">Clear</button>'
            : '<button id="lpPickShown" class="btn btn-ghost lp-btn">Select all shown</button>') + '</div>';
  return head + sorts + pickBar + '<div class="lp-roster">' + shown.map(b =>
    '<div class="lp-row' + (String(b.id) === String(lpState.selected) ? ' active' : '') + '" data-lp-bot="' + escapeHtml(String(b.id)) + '">' +
      '<input type="checkbox" class="lp-pick" data-lp-pick="' + escapeHtml(String(b.id)) + '"' + (lpState.picked.has(String(b.id)) ? ' checked' : '') + ' title="Select">' +
      lpDot(b) +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(b.name)) + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(lpClassName(b.classId)) + ' &#183; ' + escapeHtml(lpWhere(b) || lpActivity(b)) + '</div></div>' +
      (lpState.removing.has(String(b.id)) ? '<span class="lp-removing">removing</span>' : '') +
      '<div class="lp-row-lv">Lv ' + escapeHtml(String(b.level)) + '</div>' +
    '</div>').join('') + '</div>' +
    (rows.length > shown.length ? '<div class="lp-empty">Showing the first ' + LP_ROSTER_LIMIT + ' of ' + rows.length + '. Narrow the filters to see the rest.</div>' : '');
}
// Clans: every living clan, and every real player's clan with a living bot in it. A clan opens as a card with its members;
// a bot member opens that bot. The server writes them into the snapshot ("clans") with every monitor update.
const LP_CLAN_SORTS = {
  level:   { label: "Level",    cmp: (a, b) => (Number(b.level) - Number(a.level)) || (lpClanCount(b) - lpClanCount(a)) || String(a.name).localeCompare(String(b.name)) },
  members: { label: "Members",  cmp: (a, b) => (lpClanCount(b) - lpClanCount(a)) || String(a.name).localeCompare(String(b.name)) },
  treasury:{ label: "Treasury", cmp: (a, b) => (Number(b.treasury) || 0) - (Number(a.treasury) || 0) },
  name:    { label: "Name",     cmp: (a, b) => String(a.name).localeCompare(String(b.name)) }
};
function lpClanCount(c){ return Array.isArray(c.members) ? c.members.length : 0; }
function lpClansHtml(){
  const clans = (lpState.data && Array.isArray(lpState.data.clans)) ? lpState.data.clans : null;
  if (!clans) return '<div class="lp-empty">' + (lpState.data ? 'No clans in this snapshot. Living clans may be off (LivingClans in module.ini), or the server has not written one since the update.' : 'No snapshot loaded yet.') + '</div>';
  if (lpState.clan != null){
    const clan = clans.find(c => String(c.id) === String(lpState.clan));
    if (clan) return lpClanHtml(clan);
    lpState.clan = null;
  }
  const sort = LP_CLAN_SORTS[lpState.clanSort] || LP_CLAN_SORTS.level;
  const sorts = '<div class="lp-seg">' + Object.keys(LP_CLAN_SORTS).map(k => '<button data-lp-clansort="' + k + '"' + (k === lpState.clanSort ? ' class="active"' : '') + '>' + LP_CLAN_SORTS[k].label + '</button>').join('') + '</div>';
  if (!clans.length) return sorts + '<div class="lp-empty">No clans yet. Living clans are founded by bots of level 10 and up.</div>';
  const living = clans.filter(c => c.living).length;
  return sorts + '<div class="lp-roster">' + clans.slice().sort(sort.cmp).map(c =>
    '<div class="lp-row" data-lp-clan="' + escapeHtml(String(c.id)) + '">' +
      '<div class="lp-avatar lp-clan-lv">' + escapeHtml(String(c.level)) + '<small>Lv</small></div>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(c.name)) + (c.living ? '' : ' <span class="lp-muted">(player clan)</span>') + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(String(c.leader || "")) + ' &#183; ' + lpNum(c.treasury) + ' adena</div></div>' +
      '<div class="lp-row-lv">' + lpClanCount(c) + ' / ' + escapeHtml(String(c.cap)) + '</div>' +
    '</div>').join('') + '</div>' +
    '<div class="lp-empty">' + living + ' living clan' + (living === 1 ? '' : 's') + ((clans.length > living) ? (', ' + (clans.length - living) + ' player clan' + (clans.length - living === 1 ? '' : 's') + ' with bots') : '') + '. Click a clan to see its members.</div>';
}
const LP_CLAN_ROLES = { leader: "Leader", officer: "Officer", member: "Member", academy: "Academy" };
function lpClanHtml(c){
  const tile = (label, value, sub) => '<div class="lp-tile"><span>' + label + '</span><b>' + value + '</b>' + (sub ? '<small>' + sub + '</small>' : '') + '</div>';
  const kv = rows => '<dl class="lp-kv">' + rows.filter(r => r[1] != null && r[1] !== "").map(r => '<dt>' + escapeHtml(r[0]) + '</dt><dd>' + escapeHtml(String(r[1])) + '</dd>').join('') + '</dl>';
  const members = Array.isArray(c.members) ? c.members.slice() : [];
  const order = { leader: 0, officer: 1, member: 2, academy: 3 };
  members.sort((a, b) => ((order[a.role] ?? 9) - (order[b.role] ?? 9)) || (Number(b.level) - Number(a.level)) || String(a.name).localeCompare(String(b.name)));
  const online = members.filter(m => m.online).length;
  const roster = members.length ? '<div class="lp-roster">' + members.map(m => {
    const mood = (m.mood == null) ? '' : (m.moodWhy ? ('unhappy ' + m.mood + '/100, ' + m.moodWhy) : 'content');
    const joined = m.joined ? ('joined ' + new Date(Number(m.joined)).toLocaleDateString()) : '';
    const sub = [lpClassName(m.classId), Number(m.bot) > 0 ? (m.live ? 'bot, live' : 'bot') : 'player', joined, mood].filter(Boolean).join(' \u00b7 ');
    return '<div class="lp-row"' + (Number(m.bot) > 0 ? ' data-lp-bot="' + escapeHtml(String(m.bot)) + '"' : '') + '>' +
      '<i class="lp-dot" style="background:' + (m.online ? '#5fbf6a' : '#777') + '" title="' + (m.online ? 'Online' : 'Offline') + '"></i>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(m.name)) + ' <span class="lp-muted">' + escapeHtml(LP_CLAN_ROLES[m.role] || String(m.role)) + '</span></div>' +
      '<div class="lp-row-sub">' + escapeHtml(sub) + '</div></div>' +
      '<div class="lp-row-lv">Lv ' + escapeHtml(String(m.level)) + '</div>' +
    '</div>';
  }).join('') + '</div>' : '<p class="lp-muted">No members.</p>';
  return '<div class="lp-card">' +
    '<div class="lp-card-head">' +
      '<div class="lp-avatar">' + escapeHtml(String(c.level)) + '<small>Lv</small></div>' +
      '<div class="lp-card-id"><h3>' + escapeHtml(String(c.name)) + '</h3><div>Led by ' + escapeHtml(String(c.leader || "?")) + '</div>' +
      '<span class="lp-pill">' + (c.living ? 'Living clan' : 'Player clan') + '</span></div>' +
    '</div>' +
    '<div class="lp-card-actions"><button id="lpBackToClans" class="btn btn-ghost lp-btn">All clans</button>' +
      (Number(c.leaderBot) > 0 ? '<button class="btn btn-ghost lp-btn" data-lp-bot="' + escapeHtml(String(c.leaderBot)) + '">Open the leader</button>' : '') + '</div>' +
    '<div class="lp-tiles">' +
      tile("Members", members.length + ' / ' + escapeHtml(String(c.cap)), online + ' online') +
      tile("Treasury", lpNum(c.treasury), Number(c.waiting) > 0 ? ('+' + lpNum(c.waiting) + ' waiting') : 'adena') +
      tile("Reputation", lpNum(c.reputation)) +
    '</div>' +
    '<div class="lp-section"><h4>Clan</h4>' + kv([
      ["Rolled size", c.size], ["Aims for level", c.ambition], ["Tithe", (c.tithe == null) ? null : (c.tithe + '%')], ["Stance", c.stance], ["Alliance", c.ally], ["Crest set", c.crest]
    ]) + '</div>' +
    lpClanGoalsHtml(c) +
    '<div class="lp-section"><h4>Members</h4>' + roster + '</div>' +
  '</div>';
}
// A living clan's goals with their progress, and its log, newest first.
function lpClanGoalsHtml(c){
  if (!c.living) return '';
  const goals = Array.isArray(c.goals) ? c.goals : [];
  const kinds = { level: "Level", gear: "Gear", craft: "Craft", raid: "Raid" };
  const list = goals.length ? '<div class="lp-roster">' + goals.map(g => {
    const need = Number(g.need) || 1;
    const share = Math.max(0, Math.min(100, Math.round(100 * (Number(g.progress) || 0) / need)));
    const since = g.setAt ? ('since ' + new Date(Number(g.setAt)).toLocaleString()) : '';
    const budget = Number(g.budget);
    // A goal that buys nothing (a level paid in SP and adena, a raid) shows what it waits on instead of a budget.
    const spent = (g.spends !== false && budget >= 0 && g.budget !== undefined) ? ('spent ' + (Number(g.spent) || 0).toLocaleString() + ' of ' + budget.toLocaleString() + ' adena') : '';
    const waits = g.waits ? String(g.waits) : '';
    const sub = [g.kind === 'craft' ? ('materials ' + (Number(g.progress) || 0) + ' / ' + need) : '', spent, waits, since].filter(Boolean).join(' \u00b7 ');
    return '<div class="lp-row"' + (Number(g.forBot) > 0 ? ' data-lp-bot="' + escapeHtml(String(g.forBot)) + '"' : '') + '>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(g.text)) + ' <span class="lp-muted">' + escapeHtml(kinds[g.kind] || String(g.kind)) + '</span></div>' +
      '<div class="lp-row-sub">' + escapeHtml(sub) + '</div></div>' +
      (g.kind === 'craft' ? '<div class="lp-row-lv">' + share + '%</div>' : '') +
    '</div>';
  }).join('') + '</div>' : '<p class="lp-muted">No goals yet. The leader sets them on its next pass.</p>';
  const log = Array.isArray(c.log) ? c.log.slice().reverse() : [];
  const lines = log.length ? '<div class="lp-roster">' + log.map(l =>
    '<div class="lp-row"><div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(l.text)) + '</div>' +
    '<div class="lp-row-sub">' + escapeHtml(new Date(Number(l.at)).toLocaleString()) + '</div></div></div>').join('') + '</div>' : '<p class="lp-muted">Nothing yet.</p>';
  return '<div class="lp-section"><h4>Goals</h4>' + list + '</div><div class="lp-section"><h4>Clan log</h4>' + lines + '</div>';
}
// Rankings: the top twenty of the shown bots by level (then progress into the level), adena, gear grade, or kills.
const LP_RANKS = {
  level: { label: "Level", value: b => Number(b.level) || 0, tie: b => Number(b.levelProgress) || 0, show: b => "Lv " + b.level },
  adena: { label: "Adena", value: b => Number(b.adena) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.adena) || 0).toLocaleString() + " adena" },
  gear:  { label: "Gear", value: b => lpGearScore(b), tie: b => Number(b.level) || 0, show: b => lpGear(b) },
  kills: { label: "Kills", value: b => Number(b.kills) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.kills) || 0).toLocaleString() + " kills" }
};
function lpRankingsHtml(bots){
  const key = LP_RANKS[lpState.rank] ? lpState.rank : "level";
  const r = LP_RANKS[key];
  const top = bots.slice().sort((a, b) => (r.value(b) - r.value(a)) || (r.tie(b) - r.tie(a)) || String(a.name).localeCompare(String(b.name))).slice(0, 20);
  const tabs = '<div class="lp-seg">' + Object.keys(LP_RANKS).map(k => '<button data-lp-rank="' + k + '"' + (k === key ? ' class="active"' : '') + '>' + LP_RANKS[k].label + '</button>').join('') + '</div>';
  if (!top.length) return tabs + '<div class="lp-empty">No bots to rank.</div>';
  return tabs + '<div class="lp-roster">' + top.map((b, i) =>
    '<div class="lp-row' + (String(b.id) === String(lpState.selected) ? ' active' : '') + '" data-lp-bot="' + escapeHtml(String(b.id)) + '">' +
      '<div class="lp-rank' + (i < 3 ? ' top' + (i + 1) : '') + '">' + (i + 1) + '</div>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(b.name)) + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(String(b.race)) + ' ' + escapeHtml(lpClassName(b.classId)) + '</div></div>' +
      '<div class="lp-row-lv">' + escapeHtml(r.show(b)) + '</div>' +
    '</div>').join('') + '</div>' +
    '<div class="lp-empty">Top 20 of the bots the filters show.</div>';
}
// Overview: how the shown bots split by state, race and level band, as bars.
function lpOverviewHtml(bots){
  const group = (keyOf) => { const m = {}; bots.forEach(b => { const k = keyOf(b); m[k] = (m[k] || 0) + 1; }); return m; };
  const bars = (title, counts, order, colorOf, labelOf) => {
    const keys = order || Object.keys(counts).sort((a, b) => counts[b] - counts[a]);
    const max = Math.max(1, ...keys.map(k => counts[k] || 0));
    return '<div class="lp-section"><h4>' + title + '</h4>' + keys.map(k =>
      '<div class="lp-bar-row"><span class="lp-bar-label">' + escapeHtml(labelOf ? labelOf(k) : k) + '</span>' +
      '<span class="lp-bar-track"><span class="lp-bar-fill" style="width:' + Math.round(100 * (counts[k] || 0) / max) + '%;background:' + (colorOf ? colorOf(k) : 'var(--gold)') + '"></span></span>' +
      '<b>' + lpNum(counts[k] || 0) + '</b></div>').join('') + '</div>';
  };
  if (!bots.length) return '<div class="lp-empty">' + (lpBots().length ? 'No bots match the filters.' : 'No snapshot loaded yet.') + '</div>';
  const band = b => { const l = Number(b.level) || 1; if (l < 10) return "1-9"; const lo = Math.floor(l / 10) * 10; return lo + "-" + (lo + 9); };
  const bandOrder = Object.keys(group(band)).sort((a, b) => parseInt(a, 10) - parseInt(b, 10));
  const all = lpBots().length;
  const reduce = '<div class="lp-section"><h4>Number of bots</h4>' +
    '<p class="lp-muted">' + lpNum(all) + ' bots now' + (lpTargetSize() != null ? ', set to ' + lpNum(lpTargetSize()) : '') + '. To have fewer, pick a number: that many random bots are chosen for you to check before anything is removed.</p>' +
    '<div class="lp-reduce"><input id="lpReduceTo" type="number" min="0" max="' + all + '" placeholder="' + Math.max(0, all - 1) + '">' +
    '<button id="lpReduceGo" class="btn btn-ghost lp-btn lp-danger">Reduce</button></div>' +
    '<p class="lp-muted" style="margin-top:12px">Start over: delete every bot and wipe the market data. New bots are born until the population is full again.</p>' +
    '<button id="lpResetGo" class="btn btn-ghost lp-btn lp-danger">Reset population</button></div>';
  return reduce + '<div class="lp-empty" style="text-align:left;margin-top:0">' + lpNum(bots.length) + ' bots shown.</div>' +
    bars("State", group(lpCat), Object.keys(LP_CATS), k => LP_CATS[k].color, k => LP_CATS[k].label) +
    bars("Race", group(b => String(b.race))) +
    bars("Level band", group(band), bandOrder) +
    bars("Doing now", group(lpActivity));
}
// ---- market ----
// The module writes LivingPopulation-market.json next to the snapshot: the bots' money in and out by kind, the
// town stock on offer and what moved through it, for the whole server and per town, over the last hour and day.
const LP_MARKET_FILE = "LivingPopulation-market.json";
async function lpLoadMarket(){
  const dir = lpState.logDir;
  if (!dir){
    lpState.market = null;
    lpState.marketNote = "The market file sits next to the snapshot. Open your game folder (top of the page) instead of loading a single file.";
  } else {
    try{
      lpState.market = JSON.parse(await (await (await dir.getFileHandle(LP_MARKET_FILE)).getFile()).text());
      lpState.marketNote = "";
    }catch(err){
      lpState.market = null;
      lpState.marketNote = (err && err.name === "NotFoundError")
        ? "No market file yet. A server with this version of the module writes it together with the snapshot."
        : "The market file could not be read or parsed.";
    }
  }
  if (lpState.view === "market") lpRenderMarket();
}
function lpSetView(v){
  lpState.view = v === "market" ? "market" : "map";
  const market = lpState.view === "market";
  document.querySelectorAll("#lpView button").forEach(b => b.classList.toggle("active", b.dataset.lpView === lpState.view));
  const el = id => document.getElementById(id);
  if (el("lpMarket")) el("lpMarket").hidden = !market;
  if (el("lpFilters")) el("lpFilters").hidden = market;
  const main = document.querySelector("#lpRoot .lp-main");
  if (main) main.hidden = market;
  if (market) lpRenderMarket(); else lpFitHeight();
}
function lpAdena(v){ return lpNum(Math.round(Number(v) || 0)); }
function lpSigned(v){
  const n = Math.round(Number(v) || 0);
  return '<span class="' + (n > 0 ? "lp-mk-good" : n < 0 ? "lp-mk-bad" : "") + '">' + (n > 0 ? "+" : "") + n.toLocaleString() + '</span>';
}
function lpAge(ms){
  const m = Math.max(0, Math.floor(ms / 60000));
  if (m < 60) return m + " min";
  const h = Math.floor(m / 60);
  if (h < 48) return h + " h " + (m % 60) + " min";
  return Math.floor(h / 24) + " days " + (h % 24) + " h";
}
function lpRenderMarket(){
  const el = document.getElementById("lpMarket");
  if (!el || el.hidden) return;
  const keep = el.scrollTop;
  // The tables scroll on their own too: keep where each one was, unless another town or span is now shown.
  const scope = lpState.mTown + ":" + lpState.mSpan;
  const inner = (el.dataset.lpScope === scope) ? Array.from(el.querySelectorAll(".lp-mk-scroll"), box => box.scrollTop) : [];
  el.innerHTML = lpMarketHtml(lpState.market);
  el.dataset.lpScope = scope;
  el.querySelectorAll(".lp-mk-scroll").forEach((box, i) => { if (inner[i]) box.scrollTop = inner[i]; });
  el.scrollTop = keep;
  el.onclick = ev => {
    const town = ev.target.closest("[data-lp-town]");
    if (town){ lpState.mTown = town.dataset.lpTown; el.scrollTop = 0; lpRenderMarket(); return; }
    const span = ev.target.closest("button[data-lp-span]");
    if (span){ lpState.mSpan = span.dataset.lpSpan; lpRenderMarket(); }
  };
}
function lpMarketHtml(m){
  if (!m || !m.server) return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9878;</div><strong>No market data</strong>' + escapeHtml(lpState.marketNote || "Waiting for the first market file.") + '</div>';
  const towns = Array.isArray(m.towns) ? m.towns : [];
  if (lpState.mTown && !towns.some(t => t.name === lpState.mTown)) lpState.mTown = "";
  const scope = lpState.mTown ? towns.find(t => t.name === lpState.mTown) : m.server;
  const span = lpState.mSpan === "hour" ? "hour" : "day";
  const spanWords = span === "hour" ? "last hour" : "last day";
  const now = Number(m.generatedAt) || Date.now();
  const since = Number(m.countingSince) || now;
  const flows = Array.isArray(m.flows) ? m.flows : [];
  const moves = Array.isArray(m.moves) ? m.moves : [];
  const money = (scope[span] || {});
  const moneyFlows = money.flows || {};
  const head = '<div class="lp-mk-head">' +
    '<div class="lp-mk-towns"><button data-lp-town="" class="' + (lpState.mTown ? "" : "active") + '">Whole server</button>' +
      towns.map(t => '<button data-lp-town="' + escapeHtml(t.name) + '" class="' + (lpState.mTown === t.name ? "active" : "") + '">' + escapeHtml(t.name) + '</button>').join('') + '</div>' +
    '<div class="lp-seg"><button data-lp-span="hour" class="' + (span === "hour" ? "active" : "") + '">Last hour</button><button data-lp-span="day" class="' + (span === "day" ? "active" : "") + '">Last day</button></div>' +
    '</div>' +
    '<p class="lp-muted">Written ' + escapeHtml(new Date(now).toLocaleTimeString()) + '. Counting since ' + escapeHtml(new Date(since).toLocaleString()) +
      (now - since < (span === "hour" ? 3600000 : 86400000) ? ' (' + lpAge(now - since) + ' ago, so the ' + spanWords + ' is not full yet)' : '') +
      '. The counters start again when the server restarts.' +
      (lpState.mTown ? ' Money a bot gets or spends outside a town, like adena from monsters, shows only for the whole server.' : '') + '</p>';
  const stock = scope.stock || {};
  const tiles = '<div class="lp-tiles lp-mk-tiles">' +
    '<div class="lp-tile"><span>Money in</span><b>' + lpAdena(money.in) + '</b></div>' +
    '<div class="lp-tile"><span>Money out</span><b>' + lpAdena(money.out) + '</b></div>' +
    '<div class="lp-tile"><span>Net</span><b>' + lpSigned((money.in || 0) - (money.out || 0)) + '</b></div>' +
    '<div class="lp-tile" title="Only money from or to the game itself, leaving out what bots pay each other"><span>Net from outside</span><b>' + lpSigned((money.externalIn || 0) - (money.externalOut || 0)) + '</b></div>' +
    '<div class="lp-tile"><span>Items in stock</span><b>' + lpNum(stock.count || 0) + '</b></div>' +
    '<div class="lp-tile" title="What the stock would fetch from an NPC vendor"><span>Stock value</span><b>' + lpAdena(stock.value) + '</b></div>' +
    '</div>';
  const flowTable = (income) => {
    const rows = flows.filter(f => !!f.income === income).map(f => ({ f, v: Number(moneyFlows[f.key]) || 0 })).filter(r => r.v > 0).sort((a, b) => b.v - a.v);
    const total = rows.reduce((s, r) => s + r.v, 0);
    return '<div class="lp-section"><h4>' + (income ? "Money in" : "Money out") + ', ' + spanWords + '</h4>' +
      (rows.length ? '<table class="lp-mk-table"><thead><tr><th>Kind</th><th class="n">Adena</th><th class="n">Share</th></tr></thead><tbody>' +
        rows.map(r => '<tr><td>' + escapeHtml(r.f.label) + (r.f.external ? '' : '<span class="lp-mk-tag" title="Moves between bots: it adds no new adena to the server">bot to bot</span>') + '</td>' +
          '<td class="n">' + lpAdena(r.v) + '</td><td class="n">' + Math.round(100 * r.v / Math.max(1, total)) + '%</td></tr>').join('') +
        '</tbody><tfoot><tr><td>Total</td><td class="n">' + lpAdena(total) + '</td><td></td></tr></tfoot></table>'
        : '<p class="lp-muted">Nothing in the ' + spanWords + '.</p>') + '</div>';
  };
  const market = (scope.market || {})[span] || {};
  const moveTable = '<div class="lp-section"><h4>Town stock moves, ' + spanWords + '</h4>' +
    '<table class="lp-mk-table"><thead><tr><th>Move</th><th class="n">Items</th><th class="n">Adena</th></tr></thead><tbody>' +
    moves.map(mv => { const r = market[mv.key] || {}; return '<tr><td>' + (mv.in ? "&#8595; " : "&#8593; ") + escapeHtml(mv.label) + '</td><td class="n">' + lpNum(r.count || 0) + '</td><td class="n">' + (r.adena ? lpAdena(r.adena) : "-") + '</td></tr>'; }).join('') +
    '</tbody></table><p class="lp-muted">&#8595; adds to the stock, &#8593; takes from it. Adena is what changed hands, so loot that hunters add shows none.</p></div>';
  const moveLabel = {}; moves.forEach(mv => moveLabel[mv.key] = mv.label);
  const countKey = span === "hour" ? "hourCount" : "dayCount", adenaKey = span === "hour" ? "hourAdena" : "dayAdena";
  const top = (Array.isArray(scope.top) ? scope.top : []).filter(r => Number(r[countKey]) > 0)
    .sort((a, b) => (Number(b[adenaKey]) - Number(a[adenaKey])) || (Number(b[countKey]) - Number(a[countKey]))).slice(0, 60);
  const topTable = '<div class="lp-section"><h4>Items that moved most, ' + spanWords + '</h4>' +
    (top.length ? '<div class="lp-mk-scroll"><table class="lp-mk-table"><thead><tr><th>Item</th><th>Move</th><th class="n">Count</th><th class="n">Adena</th></tr></thead><tbody>' +
      top.map(r => '<tr><td>' + escapeHtml(String(r.name)) + '</td><td>' + escapeHtml(moveLabel[r.move] || r.move) + '</td><td class="n">' + lpNum(Number(r[countKey])) + '</td><td class="n">' + (Number(r[adenaKey]) ? lpAdena(r[adenaKey]) : "-") + '</td></tr>').join('') +
      '</tbody></table></div>' : '<p class="lp-muted">Nothing moved in the ' + spanWords + '.</p>') + '</div>';
  let extra = "";
  if (!lpState.mTown){
    const bands = Array.isArray(m.server.bands) ? m.server.bands : [];
    extra += '<div class="lp-section"><h4>Bots by level band</h4><table class="lp-mk-table"><thead><tr><th>Levels</th><th class="n">Bots</th><th class="n">Adena held</th><th class="n">Per bot</th>' +
      '<th class="n">In, ' + spanWords + '</th><th class="n">Out, ' + spanWords + '</th></tr></thead><tbody>' +
      bands.map(b => { const w = b[span] || {}; return '<tr><td>' + escapeHtml(String(b.band)) + '</td><td class="n">' + lpNum(b.bots || 0) + '</td><td class="n">' + lpAdena(b.adena) + '</td>' +
        '<td class="n">' + (b.bots ? lpAdena((b.adena || 0) / b.bots) : "-") + '</td><td class="n">' + lpAdena(w.in) + '</td><td class="n">' + lpAdena(w.out) + '</td></tr>'; }).join('') +
      '</tbody></table></div>';
    extra += '<div class="lp-section"><h4>Towns</h4>' + (towns.length ? '<table class="lp-mk-table"><thead><tr><th>Town</th><th class="n">Items in stock</th><th class="n">Stock value</th>' +
      '<th class="n">Sold to players</th><th class="n">Money in</th><th class="n">Money out</th></tr></thead><tbody>' +
      towns.map(t => { const w = t[span] || {}; const sold = ((t.market || {})[span] || {}).SOLD_TO_PLAYER || {}; const st = t.stock || {};
        return '<tr class="lp-mk-click" data-lp-town="' + escapeHtml(t.name) + '" title="Open this town"><td>' + escapeHtml(t.name) + '</td><td class="n">' + lpNum(st.count || 0) + '</td><td class="n">' + lpAdena(st.value) + '</td>' +
          '<td class="n">' + lpNum(sold.count || 0) + '</td><td class="n">' + lpAdena(w.in) + '</td><td class="n">' + lpAdena(w.out) + '</td></tr>'; }).join('') +
      '</tbody></table>' : '<p class="lp-muted">No town has stock or money moves yet.</p>') + '</div>';
  } else {
    const offers = (Array.isArray(scope.offers) ? scope.offers : []).slice().sort((a, b) => (Number(a.since) - Number(b.since)) || (Number(b.count) * Number(b.value) - Number(a.count) * Number(a.value)));
    extra += '<div class="lp-section"><h4>On offer in ' + escapeHtml(scope.name) + ' (' + lpNum(offers.length) + ' items)</h4>' +
      (offers.length ? '<div class="lp-mk-scroll"><table class="lp-mk-table"><thead><tr><th>Item</th><th class="n">Count</th><th class="n" title="How many the town trader buys before it stops (Giran has its own, higher caps)">Cap</th><th class="n">Vendor price</th><th class="n">Value</th><th class="n" title="Since the stock of this item was last empty, or since the counters started">Waiting</th></tr></thead><tbody>' +
        offers.map(o => '<tr><td>' + escapeHtml(String(o.name)) + '</td><td class="n">' + lpNum(Number(o.count)) + '</td><td class="n">' + (o.cap === undefined ? "-" : (Number(o.count) >= Number(o.cap) ? '<b>full</b> (' + lpNum(Number(o.cap)) + ')' : lpNum(Number(o.cap)))) + '</td><td class="n">' + lpAdena(o.value) + '</td>' +
          '<td class="n">' + lpAdena(Number(o.count) * Number(o.value)) + '</td><td class="n">' + lpAge(now - Number(o.since || now)) + '</td></tr>').join('') +
        '</tbody></table></div><p class="lp-muted">Longest waiting first. Value is what an NPC vendor would pay.</p>' : '<p class="lp-muted">Nothing on offer.</p>') + '</div>';
  }
  return head + tiles + '<div class="lp-mk-grid">' + flowTable(true) + flowTable(false) + '</div>' + extra + '<div class="lp-mk-grid">' + moveTable + topTable + '</div>';
}
// ---- removing bots ----
// The monitor cannot reach the server: it writes a request file next to the snapshot, which the module reads on its
// next tick (or at its next start). Each bot is named by id and name, so a stale request never removes another bot.
const LP_REQ_FILE = "LivingPopulation-requests.json";
function lpTargetSize(){
  const v = getVal(LP_MODULE_FILE, "PopulationSize");
  const n = parseInt(v, 10);
  return Number.isFinite(n) ? n : null;
}
async function lpWriteRequest(bots, populationSize, reset){
  const dir = lpState.logDir;
  if (!dir){ toast("Open your game folder first (top of the page), so the monitor can reach the server's log folder.", true); return false; }
  const req = { remove: [] };
  try{
    const old = JSON.parse(await (await (await dir.getFileHandle(LP_REQ_FILE)).getFile()).text());
    if (Array.isArray(old.remove)) req.remove = old.remove;
    if (old.populationSize != null) req.populationSize = old.populationSize;
    if (old.resetPopulation === true) req.resetPopulation = true;
    if (Array.isArray(old.give)) req.give = old.give; // gifts still waiting for the server
  }catch(_){ /* no request waiting */ }
  const have = new Set(req.remove.map(r => String(r.id)));
  bots.forEach(b => { if (!have.has(String(b.id))) req.remove.push({ id: Number(b.id), name: String(b.name) }); });
  if (populationSize != null) req.populationSize = populationSize;
  if (reset) req.resetPopulation = true;
  const fh = await dir.getFileHandle(LP_REQ_FILE, { create: true });
  const w = await fh.createWritable();
  await w.write(JSON.stringify(req));
  await w.close();
  return true;
}
// Keep the settings file in step with a lowered bot count, so a restart does not bring the removed bots back.
async function lpSaveTargetSize(n){
  const f = state.files[LP_MODULE_FILE];
  if (!f) return false;
  const wasDirty = f.dirty;
  setVal(LP_MODULE_FILE, "PopulationSize", String(n));
  if (wasDirty || state.mode !== "fs" || !f.fileHandle) return false; // left for Save changes
  const text = serializeIni(f);
  const w = await f.fileHandle.createWritable();
  await w.write(text);
  await w.close();
  f.original = text.replace(/\r\n/g, "\n");
  f.dirty = false;
  refreshDirtyUI();
  return true;
}
async function lpRemove(bots, lower){
  const target = lpTargetSize();
  const now = target != null ? target : lpBots().length;
  const size = lower ? Math.max(0, now - bots.length) : null;
  if (!(await lpWriteRequest(bots, size))) return;
  bots.forEach(b => { lpState.removing.add(String(b.id)); lpState.picked.delete(String(b.id)); });
  let saved = false;
  if (size != null){ try{ saved = await lpSaveTargetSize(size); }catch(_){ saved = false; } }
  toast(bots.length + (bots.length === 1 ? " bot" : " bots") + " will be removed on the server's next tick (or its next start)." +
    (size != null ? (saved ? " Number of bots set to " + size + "." : " Save changes to keep the number of bots at " + size + ".") : ""));
  lpRenderSide();
}
function lpRemoveListHtml(bots){
  return '<ol class="lp-remove-list">' + bots.slice().sort((a, b) => Number(b.level) - Number(a.level)).map(b =>
    '<li>' + escapeHtml(String(b.name)) + ' &#183; Lv ' + escapeHtml(String(b.level)) + ' ' + escapeHtml(lpClassName(b.classId)) + '</li>').join('') + '</ol>';
}
function lpConfirmRemove(bots){
  bots = bots.filter(b => !lpState.removing.has(String(b.id)));
  if (!bots.length) return;
  const target = lpTargetSize();
  const body = '<p>' + (bots.length === 1 ? 'This bot, its character and everything it owns are' : 'These ' + bots.length + ' bots, their characters and everything they own are') + ' deleted for good:</p>' +
    lpRemoveListHtml(bots) +
    '<label><input type="checkbox" id="lpLower" checked> Also lower the number of bots' + (target != null ? ' (' + target + ' to ' + Math.max(0, target - bots.length) + ')' : '') + '</label>' +
    '<p class="muted">Unticked, new level 1 bots are born to take their place.</p>';
  psModal(bots.length === 1 ? "Delete " + bots[0].name + "?" : "Delete " + bots.length + " bots?", body, null,
    mask => { lpRemove(bots, mask.querySelector("#lpLower").checked); }, "Delete");
}
// Delete every bot and wipe the market data. Typed confirmation, because it cannot be undone.
function lpConfirmReset(){
  const all = lpBots().length;
  psModal("Reset the whole population?",
    '<p>This deletes <b>all ' + lpNum(all) + ' bots</b>, their characters and everything they own, and wipes the market data: ' +
    'the money and market counters, the town stock, the shot demand and the gear orders, and cancels players\' craft requests to Sateya (with any advance refunded). It also dissolves every living clan the bots made, with its warehouse, and frees any castle it held. It cannot be undone.</p>' +
    '<p>New level 1 bots are then born until the population is full again. Money owed to real players, the clans of real players and the raid timers are kept.</p>' +
    '<p>Type <b>RESET</b> to confirm:</p><input id="lpResetType" type="text" autocomplete="off" placeholder="RESET">',
    null,
    mask => {
      if (mask.querySelector("#lpResetType").value.trim() !== "RESET"){ toast("Type RESET to confirm.", true); return false; }
      (async () => {
        if (!(await lpWriteRequest([], null, true))) return;
        lpBots().forEach(b => lpState.removing.add(String(b.id)));
        toast("Reset requested. Every bot is removed and the market wiped on the server's next tick (or its next start).");
        lpRenderSide();
      })();
    }, "Reset everything");
}
function lpConfirmReduce(){
  const all = lpBots().filter(b => !lpState.removing.has(String(b.id)));
  const n = parseInt((document.getElementById("lpReduceTo") || {}).value, 10);
  if (!Number.isFinite(n) || n < 0){ toast("Enter how many bots to keep.", true); return; }
  if (n >= all.length){ toast("There are " + all.length + " bots. To have more, raise Number of bots in the Living Population settings.", true); return; }
  const pick = () => {
    const pool = all.slice();
    for (let i = pool.length - 1; i > 0; i--){ const j = Math.floor(Math.random() * (i + 1)); [pool[i], pool[j]] = [pool[j], pool[i]]; }
    return pool.slice(0, all.length - n);
  };
  let chosen = pick();
  const render = mask => { mask.querySelector("#lpReduceList").innerHTML = lpRemoveListHtml(chosen); };
  psModal("Reduce to " + n + " bots?", '<p>These ' + (all.length - n) + ' random bots, their characters and everything they own are deleted for good:</p>' +
    '<div id="lpReduceList"></div><button class="btn btn-ghost btn-sm" id="lpRepick">Pick others</button>',
    mask => { render(mask); mask.querySelector("#lpRepick").onclick = () => { chosen = pick(); render(mask); }; },
    () => {
      (async () => {
        if (!(await lpWriteRequest(chosen, n))) return;
        chosen.forEach(b => lpState.removing.add(String(b.id)));
        let saved = false;
        try{ saved = await lpSaveTargetSize(n); }catch(_){ saved = false; }
        toast((all.length - n) + " bots will be removed on the server's next tick (or its next start). " + (saved ? "Number of bots set to " + n + "." : "Save changes to keep the number of bots at " + n + "."));
        lpRenderSide();
      })();
    }, "Delete");
}
// The selected bot as a card: identity, key numbers as tiles, then what it is doing, supplies, gear, skills and its log.
function lpDetailHtml(b){
  if (!b){
    return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9678;</div><strong>No bot selected</strong>' +
      '<p>Click a bot on the map, in the Roster or in the Rankings to see what it is doing and why.</p></div>';
  }
  const cat = LP_CATS[lpCat(b)];
  const tile = (label, value, sub) => '<div class="lp-tile"><span>' + label + '</span><b>' + value + '</b>' + (sub ? '<small>' + sub + '</small>' : '') + '</div>';
  const kv = rows => '<dl class="lp-kv">' + rows.filter(r => r[1] != null && r[1] !== "" && r[1] !== "-").map(r => '<dt>' + escapeHtml(r[0]) + '</dt><dd>' + escapeHtml(String(r[1])) + '</dd>').join('') + '</dl>';
  const worn = Array.isArray(b.equipment) ? b.equipment : null;
  const gearItems = worn && worn.length
    ? '<dl class="lp-kv lp-gear">' + worn.map(w => '<dt>' + escapeHtml(String(w.slot)) + '</dt><dd>' + escapeHtml(String(w.item)) + '</dd>').join('') + '</dl>'
    : '<p class="lp-muted">' + (worn ? 'Nothing equipped.' : 'No item list for this bot.') + '</p>';
  const decisions = Array.isArray(b.decisions) ? b.decisions : [];
  const log = decisions.length
    ? '<ol class="lp-log">' + decisions.map(d => '<li><time>' + escapeHtml(new Date(Number(d.t)).toLocaleString()) + '</time>' + escapeHtml(String(d.m)) + '</li>').join('') + '</ol>'
    : '<p class="lp-muted">No decisions recorded yet.</p>';
  const quest = b.classQuest ? String(b.classQuest).toLowerCase().replace(/_/g, " ") : null;
  return '<div class="lp-card">' +
    '<div class="lp-card-head">' +
      '<div class="lp-avatar" style="border-color:' + cat.color + '">' + escapeHtml(String(b.level)) + '<small>Lv</small></div>' +
      '<div class="lp-card-id"><h3>' + escapeHtml(String(b.name)) + '</h3><div>' + escapeHtml(String(b.race)) + ' &#183; ' + escapeHtml(lpClassName(b.classId)) + '</div>' +
      '<span class="lp-pill" style="color:' + cat.color + ';border-color:' + cat.color + '">' + escapeHtml(cat.label) + '</span></div>' +
    '</div>' +
    '<div class="lp-card-actions"><button id="lpShowOnMap" class="btn btn-ghost lp-btn">Show on map</button>' +
      (lpState.cluster || lpFiltered().length ? '<button id="lpBackToRoster" class="btn btn-ghost lp-btn">Back to roster</button>' : '') +
      (lpState.removing.has(String(b.id)) ? '' : '<button id="lpGiveItem" class="btn btn-ghost lp-btn">Give item</button>') +
      (lpState.removing.has(String(b.id)) ? '<span class="lp-removing">Being removed</span>' : '<button id="lpDeleteBot" class="btn btn-ghost lp-btn lp-danger">Delete bot</button>') + '</div>' +
    '<div class="lp-tiles">' +
      tile("Adena", lpNum(b.adena)) + tile("Kills", lpNum(b.kills)) + tile("Deaths", lpNum(b.deaths)) +
      tile("Adena earned", lpNum(b.adenaEarned)) + tile("To next level", (b.levelProgress == null) ? "-" : (b.levelProgress + "%")) +
    '</div>' +
    '<div class="lp-section"><h4>Now</h4>' + kv([
      ["Doing", lpActivity(b)], ["Goal", b.goal], ["Hunting ground", b.zone], ["Town", b.town], ["Class change", quest]
    ]) + '</div>' +
    '<div class="lp-section"><h4>Clan and personality</h4>' + kv([
      ["Clan", b.clan || (Number(b.clanId) > 0 ? ("#" + b.clanId) : "none")],
      ["Clan mood", (b.clanMood == null) ? null : (b.clanMoodWhy ? ("unhappy " + b.clanMood + "/100, " + b.clanMoodWhy) : "content")]
    ]) + lpTraitsHtml(b.traits) + lpPartnersHtml(b.partners) + '</div>' +
    '<div class="lp-section"><h4>Supplies</h4>' + kv([
      ["Soulshots", lpNum(b.soulshots)], ["Potions", lpNum(b.potions) + lpPotionKinds(b.potionKinds)], ["Arrows", Number(b.arrows) > 0 ? lpNum(b.arrows) : null], ["Party", Number(b.party) > 0 ? ("with other bots (#" + b.party + ")") : null], ["Crafts", b.craftTrade ? ({ shots: "shots", gear: "gear", both: "shots and gear" }[b.craftTrade] || b.craftTrade) : null], ["Scrolls of Escape", lpNum(b.escapes)], ["Loot to sell", Number(b.loot) > 0 ? lpNum(b.loot) : null]
    ]) + '</div>' +
    (Array.isArray(b.carried) ? '<div class="lp-section"><h4>Bag</h4>' + lpItemsHtml(b.carried, "Nothing in its bag.") +
      (Number(b.itemsWorth) > 0 ? '<p class="lp-muted">What it does not keep sells for about ' + lpNum(b.itemsWorth) + ' adena in town.</p>' : '') + '</div>' : '') +
    (Array.isArray(b.warehouse) ? '<div class="lp-section"><h4>Warehouse</h4>' + lpItemsHtml(b.warehouse, "Its warehouse is empty.") + '</div>' : '') +
    '<div class="lp-section"><h4>Gear</h4><p class="lp-gear-grade">' + escapeHtml(lpGear(b)) + '</p>' + gearItems + '</div>' +
    ((b.sp != null || b.skills != null) ? '<div class="lp-section"><h4>Skills</h4>' + kv([
      ["SP", lpNum(b.sp)], ["Skills known", (b.skills == null || Number(b.skills) < 0) ? null : lpNum(b.skills)]
    ]) + '</div>' : '') +
    '<div class="lp-section"><h4>Recent decisions</h4>' + log + '</div>' +
    '<p class="lp-muted lp-pos">Position ' + (b.x != null ? lpNum(b.x) + ", " + lpNum(b.y) + ", " + lpNum(b.z) : "-") + ' &#183; id ' + escapeHtml(String(b.id)) + '</p>' +
  '</div>';
}
// A bot's traits (0 to 100) as labelled bars.
function lpTraitsHtml(t){
  if (!t) return '';
  const row = (label, v) => '<div class="lp-trait"><span>' + label + '</span><i><b style="width:' + Math.max(0, Math.min(100, Number(v) || 0)) + '%"></b></i><em>' + escapeHtml(String(Number(v) || 0)) + '</em></div>';
  return '<div class="lp-traits">' + row("Sociability", t.sociability) + row("Ambition", t.ambition) + row("Loyalty", t.loyalty) + row("Aggression", t.aggression) + (t.greed != null ? row("Greed", t.greed) : '') + '</div>';
}
// The bots it partied with most, with the number of runs together.
function lpPartnersHtml(list){
  if (!Array.isArray(list) || !list.length) return '<p class="lp-muted">Has not partied with other bots yet.</p>';
  return '<p class="lp-muted">Partied most with: ' + list.slice(0, 8).map(p => escapeHtml(String(p.name)) + ' (' + lpNum(p.runs) + 'x)').join(', ') + '</p>';
}
// A bot's items by name and count, largest stacks first.
function lpItemsHtml(items, empty){
  if (!items.length) return '<p class="lp-muted">' + empty + '</p>';
  const sorted = items.slice().sort((a, b) => Number(b.count) - Number(a.count));
  return '<dl class="lp-kv lp-gear">' + sorted.map(i => '<dt>' + escapeHtml(String(i.item)) + '</dt><dd>' + lpNum(i.count) + '</dd>').join('') + '</dl>';
}
// The gear a bot really wears, counted by grade ("Wears 7 D-grade, 4 no-grade pieces"). Bots buy gear one slot at a
// time, so the old tier stays 0 for them; the tier line is kept only for a bot whose pieces carry no grade.
const LP_GRADES = ["none", "D", "C", "B", "A", "S"];
function lpWornGrades(b){
  return Array.isArray(b.equipment) ? b.equipment.filter(w => w && LP_GRADES.includes(String(w.grade))) : [];
}
// For the Gear ranking: the average grade of the worn pieces (0 no grade to 5 S), or the grade of the owned tier.
function lpGearScore(b){
  const worn = lpWornGrades(b);
  if (worn.length) return worn.reduce((sum, w) => sum + LP_GRADES.indexOf(String(w.grade)), 0) / worn.length;
  return Math.max(0, LP_GRADES.indexOf(String(b.gearGrade)));
}
function lpGear(b){
  const worn = lpWornGrades(b);
  if (worn.length) {
    const counts = {};
    worn.forEach(w => { counts[w.grade] = (counts[w.grade] || 0) + 1; });
    const parts = LP_GRADES.slice().reverse().filter(g => counts[g]).map(g => counts[g] + " " + (g === "none" ? "no-grade" : g + "-grade"));
    return "Wears " + parts.join(", ") + (worn.length === 1 ? " piece" : " pieces");
  }
  if (b.gearGrade == null) return b.gearTier != null ? "tier " + b.gearTier : "-";
  if (!Number(b.gearLevel)) return "Starter gear (tier " + (Number(b.gearTier) || 0) + ")";
  const grade = String(b.gearGrade) === "none" ? "No-grade" : String(b.gearGrade) + "-grade";
  return grade + " set for level " + b.gearLevel + " (tier " + b.gearTier + ")";
}
/* ---- population map ----
 * The world map with the shown bots grouped into numbered circles, one set per state colour. Bots are
 * grouped by a fixed on-screen grid, so circles split apart as you zoom in. Clicking a circle lists its bots
 * in the side panel and zooms in on it; clicking a lone bot selects it. */
const lpMap = { cv: null, ctx: null, img: null, imgOk: false, cam: { x: LP_WORLD.x1, y: LP_WORLD.y1, scale: 0.001 }, clusters: [], drag: null, fitted: false };
const LP_CELL = 56;       // cluster grid size in screen pixels
const LP_MAX_SCALE = 0.25; // closest zoom, screen pixels per world unit
function lpMapInit(){
  const cv = document.getElementById("lpMap");
  if (!cv || cv._wired) return;
  cv._wired = true;
  lpMap.cv = cv; lpMap.ctx = cv.getContext("2d");
  const legend = document.getElementById("lpLegend");
  if (legend) legend.innerHTML = Object.keys(LP_CATS).map(k => '<span><span style="display:inline-block;width:10px;height:10px;border-radius:50%;margin-right:4px;background:' + LP_CATS[k].color + '"></span>' + LP_CATS[k].label + '</span>').join('');
  const img = new Image();
  img.onload = () => { lpMap.imgOk = true; lpMapDraw(); };
  img.onerror = () => { lpMap.imgOk = false; const note = document.getElementById("lpMapNote"); if (note) note.textContent = "World map image (world-map.png) not found next to this page. Bots are still shown."; };
  img.src = "world-map.png";
  lpMap.img = img;
  lpMapFitWorld();
  if (window.ResizeObserver) new ResizeObserver(() => lpMapDraw()).observe(cv);
  cv.addEventListener("wheel", ev => {
    ev.preventDefault();
    const r = cv.getBoundingClientRect();
    lpMapZoomAt(ev.clientX - r.left, ev.clientY - r.top, ev.deltaY < 0 ? 1.25 : 0.8);
  }, { passive: false });
  cv.addEventListener("pointerdown", ev => {
    cv.setPointerCapture(ev.pointerId);
    lpMap.drag = { x: ev.clientX, y: ev.clientY, camX: lpMap.cam.x, camY: lpMap.cam.y, moved: false };
    cv.style.cursor = "grabbing";
  });
  cv.addEventListener("pointermove", ev => {
    const d = lpMap.drag;
    const r = cv.getBoundingClientRect();
    if (d){
      const dx = ev.clientX - d.x, dy = ev.clientY - d.y;
      if (Math.abs(dx) + Math.abs(dy) > 4) d.moved = true;
      if (d.moved){
        lpMap.cam.x = d.camX - dx / lpMap.cam.scale;
        lpMap.cam.y = d.camY - dy / lpMap.cam.scale;
        lpMapDraw();
      }
      return;
    }
    lpMapTip(ev.clientX - r.left, ev.clientY - r.top);
  });
  cv.addEventListener("pointerup", ev => {
    const d = lpMap.drag;
    lpMap.drag = null;
    cv.style.cursor = "grab";
    if (d && !d.moved){
      const r = cv.getBoundingClientRect();
      lpMapClick(ev.clientX - r.left, ev.clientY - r.top);
    }
  });
  cv.addEventListener("pointerleave", () => { const tip = document.getElementById("lpTip"); if (tip) tip.style.display = "none"; });
  document.getElementById("lpZoomIn").onclick = () => lpMapZoomAt(cv.clientWidth / 2, cv.clientHeight / 2, 1.5);
  document.getElementById("lpZoomOut").onclick = () => lpMapZoomAt(cv.clientWidth / 2, cv.clientHeight / 2, 1 / 1.5);
  document.getElementById("lpFitBots").onclick = () => { lpMapFitBots(); lpMapDraw(); };
  document.getElementById("lpFitWorld").onclick = () => { lpMapFitWorld(); lpMapDraw(); };
}
function lpW2S(x, y){ return [(x - lpMap.cam.x) * lpMap.cam.scale, (y - lpMap.cam.y) * lpMap.cam.scale]; }
function lpMinScale(){
  const cv = lpMap.cv;
  const w = (cv && cv.clientWidth) || 600, h = (cv && cv.clientHeight) || 560;
  return Math.min(w / (LP_WORLD.x2 - LP_WORLD.x1), h / (LP_WORLD.y2 - LP_WORLD.y1)) * 0.8;
}
// Frame a world rectangle in the canvas.
function lpMapFrame(x1, y1, x2, y2){
  const cv = lpMap.cv;
  if (!cv) return;
  const w = cv.clientWidth || 600, h = cv.clientHeight || 560;
  const scale = Math.max(lpMinScale(), Math.min(LP_MAX_SCALE, Math.min(w / Math.max(1, x2 - x1), h / Math.max(1, y2 - y1))));
  lpMap.cam.scale = scale;
  lpMap.cam.x = (x1 + x2) / 2 - w / 2 / scale;
  lpMap.cam.y = (y1 + y2) / 2 - h / 2 / scale;
}
function lpMapFitWorld(){ lpMapFrame(LP_WORLD.x1, LP_WORLD.y1, LP_WORLD.x2, LP_WORLD.y2); }
function lpMapFitBots(){
  const pts = lpFiltered().filter(b => b.x != null && b.y != null);
  if (!pts.length){ lpMapFitWorld(); return; }
  let x1 = Infinity, y1 = Infinity, x2 = -Infinity, y2 = -Infinity;
  pts.forEach(b => { x1 = Math.min(x1, b.x); y1 = Math.min(y1, b.y); x2 = Math.max(x2, b.x); y2 = Math.max(y2, b.y); });
  const pad = Math.max(8000, (x2 - x1) * 0.1, (y2 - y1) * 0.1);
  lpMapFrame(x1 - pad, y1 - pad, x2 + pad, y2 + pad);
}
function lpMapZoomAt(sx, sy, factor){
  const cam = lpMap.cam;
  const wx = cam.x + sx / cam.scale, wy = cam.y + sy / cam.scale;
  cam.scale = Math.max(lpMinScale(), Math.min(LP_MAX_SCALE, cam.scale * factor));
  cam.x = wx - sx / cam.scale;
  cam.y = wy - sy / cam.scale;
  lpMapDraw();
}
function lpMapFocus(b){
  if (b.x == null || b.y == null) return;
  const r = 6000;
  lpMapFrame(b.x - r, b.y - r, b.x + r, b.y + r);
  lpMapDraw();
}
// Group the shown bots per state colour by the on-screen grid cell they fall in.
function lpMapCluster(w, h){
  const cells = new Map();
  lpFiltered().forEach(b => {
    if (b.x == null || b.y == null) return;
    const [sx, sy] = lpW2S(Number(b.x), Number(b.y));
    if (sx < -LP_CELL || sy < -LP_CELL || sx > w + LP_CELL || sy > h + LP_CELL) return;
    const cat = lpCat(b);
    const key = cat + ":" + Math.floor(sx / LP_CELL) + ":" + Math.floor(sy / LP_CELL);
    let c = cells.get(key);
    if (!c){ c = { cat: cat, ids: [], names: [], sx: 0, sy: 0 }; cells.set(key, c); }
    c.ids.push(String(b.id)); c.names.push(String(b.name));
    c.sx += sx; c.sy += sy;
  });
  return Array.from(cells.values()).map(c => {
    const n = c.ids.length;
    return { cat: c.cat, ids: c.ids, names: c.names, x: c.sx / n, y: c.sy / n, r: n === 1 ? 6 : Math.min(26, 11 + 3.2 * Math.log2(n)) };
  }).sort((a, b) => a.ids.length - b.ids.length);
}
// Keep the map on screen: no empty strip beside it once it is wider or taller than the view, centred when smaller.
function lpMapClamp(w, h){
  const cam = lpMap.cam;
  const viewW = w / cam.scale, viewH = h / cam.scale;
  const worldW = LP_WORLD.x2 - LP_WORLD.x1, worldH = LP_WORLD.y2 - LP_WORLD.y1;
  cam.x = (viewW >= worldW) ? (LP_WORLD.x1 - (viewW - worldW) / 2) : Math.min(Math.max(cam.x, LP_WORLD.x1), LP_WORLD.x2 - viewW);
  cam.y = (viewH >= worldH) ? (LP_WORLD.y1 - (viewH - worldH) / 2) : Math.min(Math.max(cam.y, LP_WORLD.y1), LP_WORLD.y2 - viewH);
}
function lpMapDraw(){
  const cv = lpMap.cv, ctx = lpMap.ctx;
  if (!cv || !ctx || !cv.clientWidth) return;
  lpMapClamp(cv.clientWidth, cv.clientHeight);
  const dpr = window.devicePixelRatio || 1;
  const w = cv.clientWidth, h = cv.clientHeight;
  if (cv.width !== Math.round(w * dpr) || cv.height !== Math.round(h * dpr)){ cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr); }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.fillStyle = "#0b1a1f";
  ctx.fillRect(0, 0, w, h);
  if (lpMap.imgOk){
    const [sx, sy] = lpW2S(LP_WORLD.x1, LP_WORLD.y1);
    const [ex, ey] = lpW2S(LP_WORLD.x2, LP_WORLD.y2);
    ctx.imageSmoothingEnabled = true;
    ctx.drawImage(lpMap.img, sx, sy, ex - sx, ey - sy);
  }
  const clusters = lpMapCluster(w, h);
  lpMap.clusters = clusters;
  const labels = lpMap.cam.scale >= 0.02;
  ctx.textAlign = "center"; ctx.textBaseline = "middle";
  clusters.forEach(c => {
    const color = LP_CATS[c.cat].color;
    const n = c.ids.length;
    ctx.beginPath(); ctx.arc(c.x, c.y, c.r, 0, Math.PI * 2);
    ctx.fillStyle = color; ctx.fill();
    ctx.lineWidth = 2; ctx.strokeStyle = "#101010cc"; ctx.stroke();
    if (n > 1){
      ctx.fillStyle = "#111";
      ctx.font = "bold " + (n > 99 ? 11 : 12) + "px ui-sans-serif,system-ui,Segoe UI,sans-serif";
      ctx.fillText(String(n), c.x, c.y + 0.5);
    } else if (labels){
      ctx.font = "12px ui-sans-serif,system-ui,Segoe UI,sans-serif";
      ctx.lineWidth = 3; ctx.strokeStyle = "#000c";
      ctx.strokeText(c.names[0], c.x, c.y - 14);
      ctx.fillStyle = "#f3ead6";
      ctx.fillText(c.names[0], c.x, c.y - 14);
    }
  });
  // Ring the selected bot so it stands out inside its circle.
  const sel = lpBots().find(b => String(b.id) === String(lpState.selected));
  if (sel && sel.x != null && sel.y != null){
    const [sx, sy] = lpW2S(Number(sel.x), Number(sel.y));
    ctx.beginPath(); ctx.arc(sx, sy, 9, 0, Math.PI * 2);
    ctx.lineWidth = 3; ctx.strokeStyle = "#ffffff"; ctx.stroke();
  }
}
function lpMapHit(x, y){
  const cs = lpMap.clusters;
  for (let i = cs.length - 1; i >= 0; i--){
    const c = cs[i];
    const dx = x - c.x, dy = y - c.y;
    if (dx * dx + dy * dy <= (c.r + 3) * (c.r + 3)) return c;
  }
  return null;
}
function lpMapClick(x, y){
  const c = lpMapHit(x, y);
  if (!c) return;
  if (c.ids.length === 1){
    lpSelect(c.ids[0]);
    return;
  }
  lpState.cluster = c.ids.slice();
  lpState.side = "roster";
  if (lpMap.cam.scale < LP_MAX_SCALE) lpMapZoomAt(x, y, 2.5);
  lpRenderView();
}
function lpMapTip(x, y){
  const tip = document.getElementById("lpTip");
  if (!tip) return;
  const c = lpMapHit(x, y);
  if (!c){ tip.style.display = "none"; lpMap.cv.style.cursor = "grab"; return; }
  lpMap.cv.style.cursor = "pointer";
  const n = c.ids.length;
  const names = c.names.slice(0, 8).join(", ") + (n > 8 ? " and " + (n - 8) + " more" : "");
  tip.textContent = (n === 1 ? "" : n + " bots, " + LP_CATS[c.cat].label.toLowerCase() + ": ") + names;
  tip.style.display = "block";
  tip.style.left = Math.min(x + 14, lpMap.cv.clientWidth - 270) + "px";
  tip.style.top = (y + 14) + "px";
}

function buildCuratedPanel(p){
  const sec = document.createElement("section");
  sec.className = "panel curated";
  sec.dataset.panel = p.id;
  const f = state.files[p.file];
  sec.innerHTML = (p.id === "livingpop" ? lpSwitchHtml("livingpop") : "") +
    '<div class="panel-head">' + (p.group ? '<p class="eyebrow">' + escapeHtml(p.group) + '</p>' : '') +
    '<h2>' + escapeHtml(p.title) + '</h2><p>' + escapeHtml(p.blurb) + '</p>' +
    '<span class="file-chip">' + escapeHtml(f ? f.relPath : p.file) + '</span>' +
    '<button type="button" class="btn btn-ghost reset-page">Reset page to defaults</button></div>' +
    (p.restart ? '<div class="note">Read only when the server starts. Save here, then restart the server to apply.</div>' : '') +
    (p.guide ? '<div class="note guide"><ul>' + p.guide.map(line => '<li>' + escapeHtml(line) + '</li>').join('') + '</ul></div>' : '');

  sec.querySelector(".reset-page").onclick = () => resetPage(p);
  const master = p.fields.find(fd => fd.master);
  if (master){
    sec.appendChild(buildMaster(p, master));
    const off = document.createElement("p");
    off.className = "off-msg hidden";
    off.textContent = "Turned off. The settings below are kept but do nothing until you turn it back on.";
    sec.appendChild(off);
  }
  const groups = document.createElement("div");
  groups.className = "groups";
  let group = null;
  p.fields.forEach(fd => {
    if (fd.master) return;
    if (fd.heading){ group = buildGroup(p, fd); groups.appendChild(group.el); return; }
    if (!group){ group = buildGroup(p, {}); groups.appendChild(group.el); }
    group.list.appendChild(buildRow(p, fd));
  });
  sec.appendChild(groups);
  return sec;
}

function makeControl(file, fd, cur){
  if (fd.type === "bool"){
    const on = /^true$/i.test((cur ?? (fd.default || "false")));
    const wrap = document.createElement("label");
    wrap.className = "toggle";
    wrap.innerHTML = '<input type="checkbox"><span class="track"></span><span class="thumb"></span>';
    const cb = wrap.querySelector("input");
    cb.checked = on;
    cb.setAttribute("aria-label", fd.label);
    cb.onchange = () => setVal(file, fd.key, cb.checked ? "True" : "False");
    return wrap;
  }
  if (fd.type === "enum"){
    const sel = document.createElement("select");
    fd.options.forEach(o => {
      const opt = document.createElement("option");
      opt.value = o; opt.textContent = o;
      if ((cur ?? fd.default) === o) opt.selected = true;
      sel.appendChild(opt);
    });
    sel.setAttribute("aria-label", fd.label);
    sel.onchange = () => setVal(file, fd.key, sel.value);
    return sel;
  }
  // numeric / text, with the unit beside the number
  const inp = document.createElement("input");
  inp.type = (fd.type === "int" || fd.type === "float") ? "number" : "text";
  if (fd.type === "int") inp.step = "1";
  if (fd.type === "float") inp.step = "any";
  inp.value = (cur ?? (fd.default != null ? fd.default : ""));
  inp.placeholder = fd.default != null ? String(fd.default) : "";
  inp.setAttribute("aria-label", fd.label);
  inp.oninput = () => setVal(file, fd.key, inp.value);
  const box = document.createElement("div");
  box.className = "num";
  box.appendChild(inp);
  if (fd.unit){
    const u = document.createElement("span");
    u.className = "unit"; u.textContent = fd.unit;
    box.appendChild(u);
  }
  return box;
}

