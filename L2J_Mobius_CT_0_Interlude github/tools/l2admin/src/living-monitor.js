/* ============================================================
 * Living Population section
 * ------------------------------------------------------------
 * Renders the JSON snapshot the living-population module writes (game/log/LivingPopulation.json, or a file you
 * pick) as a section of its own: an Overview, the World map, a Bots table with a page per bot, Rankings, Clans and
 * the Market, plus a History page that replays the analysis export (living-history.js). Items show with their client icons (item-icons.webp and item-icons.js next to this page). The only
 * things it writes are the remove and reset requests the module reads on its next tick. It is safe when the module is
 * off or has not written a snapshot yet: it just says so.
 * ============================================================ */
const lpState = { source: null, timer: null, live: true, wired: false, status: { msg: "", warn: false }, data: null, selected: null, botFrom: null, cluster: null,
  rank: "level", side: "bot", sort: "level", sortDir: 1, clan: null, clanSort: "level", f: null,
  logDir: null, picked: new Set(), removing: new Set(), market: null, marketNote: "", mTown: "", mSpan: "day" };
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
const LP_TOWN_ACTIVITIES = ["in_town", "afk", "walking_to_town", "escaping", "to_zone", "race_track"];
// Plain words for the activity codes the module writes.
const LP_ACTIVITY_WORDS = {
  hunting: "Hunting", resting: "Resting in the field", in_town: "In town", afk: "AFK in town",
  walking_to_town: "Walking to town", escaping: "Casting Scroll of Escape", to_zone: "Heading to a hunting ground",
  dead: "Recovering from a death", mammon: "Walking to the Blacksmith of Mammon", race_track: "At the Monster Race Track"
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
/* ---- the section ----
 * Living Population is a section of its own in the sidebar: Overview, World map, Bots (with a page per bot),
 * Rankings, Clans, Market and Settings. All pages read the same snapshot; each has the same header with the
 * snapshot time, the population counts and the Live / Reload / Load file buttons. */
const LP_PAGES = { __lp_ov: "Overview", __lp: "World map", __lp_bots: "Bots", __lp_bot: "Bot", __lp_rank: "Rankings", __lp_clans: "Clans", __lp_custom: "Custom bots", __lp_market: "Market", __lp_hist: "History" };
function lpIsPage(id){ return Object.prototype.hasOwnProperty.call(LP_PAGES, id); }
function lpActivePage(){ return lpIsPage(state.activeTab) ? state.activeTab : null; }
function lpHeadHtml(title){
  return '<div class="lp-bar">' +
    '<div class="lp-title"><span class="lp-eyebrow">Living Population</span><strong>' + escapeHtml(title) + '</strong><span class="lp-status"></span></div>' +
    '<div class="lp-stats"></div>' +
    '<div class="lp-actions">' +
      '<label class="lp-live" title="Reload the snapshot every 5 seconds"><input type="checkbox" class="lp-auto"><span>Live</span></label>' +
      '<button type="button" data-lp-act="reload" class="btn btn-ghost lp-btn">Reload</button>' +
      '<button type="button" data-lp-act="pick" class="btn btn-ghost lp-btn">Load file</button>' +
    '</div>' +
  '</div>';
}
function lpPanel(id, html, cls){
  const sec = document.createElement("section");
  sec.className = "panel lp-panel"; sec.dataset.panel = id;
  sec.innerHTML = '<div class="lp-page ' + (cls || "lp-doc") + '">' + html + '</div>';
  sec.firstChild.addEventListener("click", lpOnClick);
  sec.firstChild.addEventListener("input", lpOnInput);
  sec.firstChild.addEventListener("change", lpOnChange);
  sec.firstChild.addEventListener("mousemove", lpHChartHover); // the economy charts of the Market and History pages
  sec.firstChild.addEventListener("mouseover", lpShowCutText);
  return sec;
}
function lpBuildPanels(){
  const body = name => '<div class="lp-body" data-lp-body="' + name + '"></div>';
  return [
    lpPanel("__lp_ov", lpHeadHtml("Overview") + body("ov")),
    lpBuildMapPanel(),
    lpPanel("__lp_bots", lpHeadHtml("Bots") + '<div class="lp-filters" data-lp-filters></div>' + body("bots")),
    lpPanel("__lp_bot", lpHeadHtml("Bot") + body("bot")),
    lpPanel("__lp_rank", lpHeadHtml("Rankings") + '<div class="lp-filters" data-lp-filters></div>' + body("rank")),
    lpPanel("__lp_clans", lpHeadHtml("Clans") + body("clans")),
    lpPanel("__lp_custom", lpHeadHtml("Custom bots") + lpCustomFormHtml() + body("custom")),
    lpPanel("__lp_market", lpHeadHtml("Market") + body("market")),
    lpBuildHistoryPanel()
  ];
}
// The world map page: a large map with a side panel for the picked bot and the roster of a circle.
function lpBuildMapPanel(){
  const sec = lpPanel("__lp",
    lpHeadHtml("World map") +
    '<div class="lp-filters" data-lp-filters></div>' +
    '<div class="lp-main" id="lpMain">' +
      '<div id="lpMapWrap" class="lp-map">' +
        '<canvas id="lpMap"></canvas>' +
        '<div class="lp-zoom">' +
          '<button type="button" id="lpZoomIn" title="Zoom in">+</button>' +
          '<button type="button" id="lpZoomOut" title="Zoom out">&#8722;</button>' +
          '<button type="button" id="lpFitBots" title="Fit the shown bots">Fit</button>' +
          '<button type="button" id="lpFitWorld" title="Show the whole world">World</button>' +
        '</div>' +
        '<div id="lpLegend" class="lp-legend"></div>' +
        '<div id="lpTip" class="lp-tip"></div>' +
        '<div id="lpMapNote" class="lp-hint">Click a circle to list its bots. Drag to pan, scroll to zoom.</div>' +
      '</div>' +
      '<aside class="lp-side">' +
        '<div id="lpSideTabs" class="lp-side-tabs">' +
          '<button type="button" data-lp-side="bot">Bot</button>' +
          '<button type="button" data-lp-side="roster">Roster <b id="lpRosterCount">0</b></button>' +
        '</div>' +
        '<div id="lpSide" class="lp-side-body"></div>' +
      '</aside>' +
    '</div>', "lp-full");
  sec.firstChild.id = "lpRoot";
  return sec;
}
// Opening any page of the section: wire the shared parts once, draw from the data in hand, then read the snapshot again.
function lpOpen(id){
  lpWireOnce();
  if (id === "__lp_hist"){ lpHistOpen(); return; } // the History page reads run files, not the snapshot
  lpHMapHome(); // the map goes back to the World map page if History borrowed it
  if (id === "__lp"){ lpMapInit(); lpFitHeight(); }
  if (id === "__lp_market") lpHEconomyStale(); // the economy file grows while the server runs: read it again on each visit
  lpRenderView();
  lpReloadFromFolder();
}
function lpWireOnce(){
  if (lpState.wired) return;
  lpState.wired = true;
  window.addEventListener("resize", lpFitHeight);
  lpSetLive(lpState.live);
}
function lpSetLive(on){
  lpState.live = !!on;
  if (lpState.timer){ clearInterval(lpState.timer); lpState.timer = null; }
  if (lpState.live) lpState.timer = setInterval(() => { if (lpActivePage()) lpRefresh(); }, 5000);
  document.querySelectorAll(".lp-page .lp-auto").forEach(cb => { cb.checked = lpState.live; cb.parentElement.classList.toggle("on", lpState.live); });
}
// Fill the window below the page header: the map page is as tall as the screen allows.
function lpFitHeight(){
  const root = document.getElementById(lpHActive() ? "lpHRoot" : "lpRoot");
  if (!root || !root.offsetParent) return;
  const top = root.getBoundingClientRect().top + window.scrollY;
  root.style.height = Math.max(lpHActive() ? 760 : 560, window.innerHeight - top - 10) + "px"; // History has four bars above its map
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
  if (lpHActive()) return; // History shows a run, not the live snapshot
  if (lpState.source && lpState.source.kind === "handle"){ await lpRenderFromHandle(lpState.source.handle); }
  else { await lpReloadFromFolder(); }
}
async function lpRenderFromHandle(fh){
  try{
    const file = await fh.getFile();
    lpState.snapFileTime = file.lastModified; // wall time the server last wrote it (generatedAt is sim time: Give item's server-off check uses this)
    const text = await file.text();
    lpState.market = null;
    await lpLoadMarket();
    lpRenderData(JSON.parse(text));
  }catch(err){
    lpSetStatus("Snapshot could not be read or parsed.", true);
  }
  lpCheckGive(); // a Give item request may have been answered
}
function lpSetStatus(msg, warn){
  lpState.status = { msg: msg || "", warn: !!warn };
  document.querySelectorAll(".lp-page .lp-status").forEach(el => { el.textContent = lpState.status.msg; el.classList.toggle("warn", lpState.status.warn); });
}
// The bots every page reads: the live snapshot's, or (History page) the replay's bots at the chosen sim time.
function lpBots(){
  if (lpHActive()) return lpHist.frameBots;
  return Array.isArray(lpState.data && lpState.data.bots) ? lpState.data.bots : [];
}
function lpBotById(id){ return lpBots().find(b => String(b.id) === String(id)); }
// ---- filters (one set, shared by the map, the Bots table and the rankings) ----
const LP_NO_FILTER = { state: "all", min: "", max: "", race: "all", cls: "all", name: "" };
lpState.f = Object.assign({}, LP_NO_FILTER);
function lpFiltersHtml(){
  const f = lpState.f;
  const opt = (v, label, cur) => '<option value="' + escapeHtml(v) + '"' + (String(cur) === String(v) ? ' selected' : '') + '>' + escapeHtml(label) + '</option>';
  const races = Array.from(new Set(lpOptionBots().map(b => String(b.race)).filter(r => r && r !== "null"))).sort();
  const classes = Array.from(new Set(lpOptionBots().map(b => String(b.classId)).filter(c => c && c !== "null" && c !== "undefined")))
    .sort((a, b) => lpClassName(a).localeCompare(lpClassName(b)));
  return '<label class="lp-search"><input data-lp-f="name" type="search" placeholder="Find a bot by name" autocomplete="off" value="' + escapeHtml(f.name) + '"></label>' +
    '<label>State <select data-lp-f="state">' + opt("all", "All", f.state) + Object.keys(LP_CATS).map(k => opt(k, LP_CATS[k].label, f.state)).join('') + '</select></label>' +
    '<label>Level <input data-lp-f="min" type="number" min="1" max="80" placeholder="1" value="' + escapeHtml(f.min) + '"><span class="muted">to</span>' +
      '<input data-lp-f="max" type="number" min="1" max="80" placeholder="80" value="' + escapeHtml(f.max) + '"></label>' +
    (races.length ? '<label>Race <select data-lp-f="race">' + opt("all", "All races", f.race) + races.map(r => opt(r, r, f.race)).join('') + '</select></label>' : '') + // a run's export has no race
    '<label>Class <select data-lp-f="cls">' + opt("all", "All classes", f.cls) + classes.map(c => opt(c, lpClassName(c), f.cls)).join('') + '</select></label>' +
    '<button type="button" data-lp-act="clear" class="btn btn-ghost lp-btn">Clear filters</button>' +
    '<span class="lp-shown"></span>';
}
// Redraw a filter bar unless the user is typing in it, so a Live refresh never steals the cursor.
function lpRenderFilters(root){
  const bar = root && root.querySelector("[data-lp-filters]");
  if (!bar) return;
  // History redraws its bots every replay step: the options only change with the run (lpHSetupReplay clears the bar then)
  if (!bar.innerHTML || (!lpHActive() && !bar.contains(document.activeElement))) bar.innerHTML = lpFiltersHtml();
  const shown = bar.querySelector(".lp-shown");
  if (shown) shown.textContent = lpNum(lpFiltered().length) + " of " + lpNum(lpBots().length) + " shown";
}
// A name as the search compares it: lower case, accents taken off (Dûnan reads dunan).
function lpFoldName(s){ return String(s || "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase(); }
// Whether a bot's name holds what was typed, with or without its accents, or with an accented letter left out
// the way the Interlude client shows it (Dûnan is "Dnan" in game).
function lpNameMatches(botName, typed){
  const raw = String(botName || "").toLowerCase();
  return lpFoldName(raw).indexOf(typed) >= 0 || raw.replace(/[^\x00-\x7f]/g, "").indexOf(typed) >= 0;
}
function lpFiltered(){
  const f = lpState.f;
  const min = parseInt(f.min, 10), max = parseInt(f.max, 10), name = lpFoldName(String(f.name || "").trim());
  return lpBots().filter(b => {
    if (f.state !== "all" && lpCat(b) !== f.state) return false;
    if (!isNaN(min) && Number(b.level) < min) return false;
    if (!isNaN(max) && Number(b.level) > max) return false;
    if (f.race !== "all" && String(b.race) !== f.race) return false;
    if (f.cls !== "all" && String(b.classId) !== f.cls) return false;
    if (name && !lpNameMatches(b.name, name)) return false;
    return true;
  });
}
function lpOnInput(ev){
  if (lpHistInput(ev)) return;
  const t = ev.target;
  if (t.dataset && t.dataset.lpF){
    lpState.f[t.dataset.lpF] = t.value;
    lpState.cluster = null;
    lpRenderView();
  }
}
function lpOnChange(ev){
  const t = ev.target;
  if (t.classList && t.classList.contains("lp-auto")) lpSetLive(t.checked);
  else if (t.id === "cb_sex") lpCustomHairRange();
  else lpHistChange(ev);
}
function lpRenderData(data){
  lpState.data = data;
  const ids = new Set((Array.isArray(data && data.bots) ? data.bots : []).map(b => String(b.id)));
  [...lpState.removing].forEach(id => { if (!ids.has(id)) lpState.removing.delete(id); });
  [...lpState.picked].forEach(id => { if (!ids.has(id)) lpState.picked.delete(id); });
  const when = data && data.generatedAt ? new Date(Number(data.generatedAt)).toLocaleTimeString() : "unknown";
  lpSetStatus("Snapshot " + when, false);
  if (!lpMap.fitted && lpBots().length && state.activeTab === "__lp"){ lpFitHeight(); lpMapFitBots(); lpMap.fitted = true; }
  lpRenderView();
}
// On the map, a picked bot shows in the side panel; anywhere else it opens the bot's own page.
function lpSelect(id){
  lpState.selected = (id == null) ? null : String(id);
  lpState.side = "bot";
  lpRenderView();
}
function lpOpenBot(id){
  lpState.selected = String(id);
  lpState.botFrom = lpActivePage() || "__lp_bots";
  openTab("__lp_bot"); // the bot page has no sidebar entry of its own, so it is drawn here
  lpOpen("__lp_bot");
}
// Redraw the page that is open: its header counts and filters, then its body.
function lpRenderView(){
  const page = lpActivePage();
  if (!page) return;
  const root = document.querySelector('.panel[data-panel="' + page + '"] .lp-page');
  if (!root) return;
  lpRenderStats(root);
  lpRenderFilters(root);
  root.querySelectorAll(".lp-auto").forEach(cb => { cb.checked = lpState.live; cb.parentElement.classList.toggle("on", lpState.live); });
  root.querySelectorAll(".lp-status").forEach(el => { el.textContent = lpState.status.msg; el.classList.toggle("warn", lpState.status.warn); });
  const body = root.querySelector("[data-lp-body]");
  const keep = body ? body.scrollTop : 0;
  const was = page + ":" + lpState.selected + ":" + lpState.clan;
  const open = (lpState._pageWas === was) ? lpOpenLists(body) : [];
  if (page === "__lp"){
    const rc = document.getElementById("lpRosterCount");
    if (rc) rc.textContent = lpState.cluster ? String(lpState.cluster.length) : String(lpFiltered().length);
    lpMapDraw();
    lpRenderSide();
  }
  else if (page === "__lp_ov") body.innerHTML = lpOverviewHtml();
  else if (page === "__lp_bots") body.innerHTML = lpBotsTableHtml();
  else if (page === "__lp_bot") body.innerHTML = lpBotPageHtml(lpBotById(lpState.selected));
  else if (page === "__lp_rank") body.innerHTML = lpRankingsHtml(lpFiltered());
  else if (page === "__lp_clans") body.innerHTML = lpClansPageHtml();
  else if (page === "__lp_custom"){ lpCustomTowns(root); body.innerHTML = lpCustomListHtml(); }
  else if (page === "__lp_market") lpRenderMarket(body);
  else if (page === "__lp_hist") lpHistRenderView(root);
  lpReopenLists(body, open);
  if (body && page !== "__lp_market" && page !== "__lp_hist" && lpState._pageWas === was) body.scrollTop = keep;
  lpState._pageWas = was;
}
function lpRenderStats(root){
  const el = root.querySelector(".lp-stats");
  if (!el) return;
  const all = lpBots();
  const counts = { hot: 0, hunt: 0, town: 0, dead: 0 };
  all.forEach(b => counts[lpCat(b)]++);
  const history = lpHActive();
  const data = history ? { total: all.length } : (lpState.data || {});
  el.innerHTML =
    '<span class="lp-stat lp-stat-total"><b>' + lpNum(data.total != null ? data.total : all.length) + '</b> bots</span>' +
    (history && lpHist.times.length ? '<span class="lp-stat" title="Sim time of this replay step (UTC)">sim <b>' + escapeHtml(lpHSimLabel(lpHist.times[lpHist.frame])) + '</b></span>' : '') +
    Object.keys(LP_CATS).map(k => '<span class="lp-stat" title="' + escapeHtml(LP_CATS[k].label) + '"><i style="background:' + LP_CATS[k].color + '"></i><b>' + lpNum(counts[k]) + '</b> ' + escapeHtml(LP_CATS[k].label.split(" (")[0].toLowerCase()) + '</span>').join('') +
    (data.directorTarget ? '<span class="lp-stat" title="The level the population director is steering bots toward">target Lv <b>' + escapeHtml(String(data.directorTarget)) + '</b></span>' : '');
}
// ---- the map's side panel: the picked bot, or the roster of the shown bots or of a clicked circle ----
function lpRenderSide(){
  const el = document.getElementById("lpSide");
  if (!el) return;
  if (lpState.side !== "roster") lpState.side = "bot";
  document.querySelectorAll("#lpSideTabs button").forEach(b => b.classList.toggle("active", b.dataset.lpSide === lpState.side));
  const byId = {};
  lpBots().forEach(b => byId[String(b.id)] = b);
  const keep = el.scrollTop;
  const same = lpState._sideWas === lpState.side + ":" + lpState.selected;
  const open = same ? lpOpenLists(el) : [];
  el.innerHTML = lpState.side === "roster" ? lpRosterHtml(byId) : lpSideCardHtml(byId[String(lpState.selected)]);
  lpReopenLists(el, open);
  if (same) el.scrollTop = keep;
  lpState._sideWas = lpState.side + ":" + lpState.selected;
}
// Text cut short with "..." shows in full when the mouse rests on it.
function lpShowCutText(ev){
  const el = ev.target;
  if (!el || !el.textContent || el.hasAttribute("title") || el.children.length) return;
  if (el.scrollWidth > el.clientWidth + 1) el.title = el.textContent.trim();
}
// Which lists ("Show as a list" and the like) are open, so a refresh draws them open again.
function lpOpenLists(el){ return el ? Array.from(el.querySelectorAll("details"), d => d.open) : []; }
function lpReopenLists(el, open){
  if (el) el.querySelectorAll("details").forEach((d, i) => { if (open[i]) d.open = true; });
}
// One click handler for every page of the section.
function lpOnClick(ev){
  const t = ev.target;
  const act = t.closest("[data-lp-act]");
  if (act){
    const a = act.dataset.lpAct;
    if (a === "reload") lpReloadFromFolder();
    else if (a === "pick") lpPickFile();
    else if (a === "clear"){ lpState.f = Object.assign({}, LP_NO_FILTER); lpState.cluster = null; const bar = act.closest("[data-lp-filters]"); if (bar) bar.innerHTML = ""; lpRenderView(); }
    else if (a === "back") openTab(lpState.botFrom && lpState.botFrom !== "__lp_bot" ? lpState.botFrom : "__lp_bots");
    else if (a === "map"){ const b = lpBotById(lpState.selected); openTab("__lp"); if (b){ lpSelect(b.id); lpMapFocus(b); } }
    else if (a === "open"){ if (lpState.selected != null) lpOpenBot(lpState.selected); }
    else if (a === "give") lpOpenGive(lpBotById(lpState.selected));
    else if (a === "why"){ const b = lpBotById(lpState.selected); if (b) lpHistOpenWhy(String(b.name)); }
    return;
  }
  if (lpHistClick(ev)) return;
  const pick = t.closest("input[data-lp-pick]");
  if (pick){ if (pick.checked) lpState.picked.add(pick.dataset.lpPick); else lpState.picked.delete(pick.dataset.lpPick); lpRenderView(); return; }
  const side = t.closest("button[data-lp-side]");
  if (side){ lpState.side = side.dataset.lpSide; lpRenderSide(); return; }
  if (t.closest("#lpPickShown")){ (lpState.cluster || lpFiltered().map(b => String(b.id))).forEach(id => lpState.picked.add(String(id))); lpRenderView(); return; }
  if (t.closest("#lpClearPicked")){ lpState.picked.clear(); lpRenderView(); return; }
  if (t.closest("#lpDeletePicked")){ lpConfirmRemove([...lpState.picked].map(id => lpBotById(id)).filter(Boolean)); return; }
  if (t.closest("#lpDeleteBot")){ const b = lpBotById(lpState.selected); if (b) lpConfirmRemove([b]); return; }
  if (t.closest("#lpReduceGo")){ lpConfirmReduce(); return; }
  if (t.closest("#lpResetGo")){ lpConfirmReset(); return; }
  if (t.closest("#cb_add")){ lpCustomSave(); return; }
  if (t.closest("#cb_cancel")){ lpCustomEdit(null); return; }
  if (t.closest("#cb_imp")){ lpCbPick(); return; }
  if (t.closest("#cb_exp")){ lpCbExport(); return; }
  if (t.closest("#cb_example")){ lpCbDownload("custom-bots-example.json", "[\n" + LP_CB_EXAMPLE.map(o => "  " + JSON.stringify(o)).join(",\n") + "\n]\n"); return; }
  if (t.closest("#cb_guide")){ lpState.cbGuide = !lpState.cbGuide; lpRenderView(); return; }
  if (t.closest("#cb_imp_go")){ lpCbSend(); return; }
  if (t.closest("#cb_imp_cancel")){ lpState.cbImport = null; lpRenderView(); return; }
  if (t.id === "cb_imp_on"){ if (lpState.cbImport) lpState.cbImport.on = t.checked; return; }
  const cb = t.closest("button[data-cb-act]");
  if (cb){ lpCustomAct(cb.dataset.cbAct, cb.dataset.cbName); return; }
  const rank = t.closest("button[data-lp-rank]");
  if (rank){ lpState.rank = rank.dataset.lpRank; lpRenderView(); return; }
  const sort = t.closest("[data-lp-sort]");
  if (sort){
    const k = sort.dataset.lpSort;
    if (lpState.sort === k) lpState.sortDir = -lpState.sortDir; else { lpState.sort = k; lpState.sortDir = 1; }
    lpRenderView(); return;
  }
  if (t.closest("#lpClusterClose")){ lpState.cluster = null; lpRenderView(); return; }
  if (t.closest("#lpBackToRoster")){ lpState.side = "roster"; lpRenderSide(); return; }
  if (t.closest("#lpBackToClans")){ lpState.clan = null; lpRenderView(); return; }
  const clanSort = t.closest("button[data-lp-clansort]");
  if (clanSort){ lpState.clanSort = clanSort.dataset.lpClansort; lpRenderView(); return; }
  const clanRow = t.closest("[data-lp-clan]");
  if (clanRow){ lpState.clan = clanRow.dataset.lpClan; if (state.activeTab !== "__lp_clans") openTab("__lp_clans"); else lpRenderView(); return; }
  const town = t.closest("[data-lp-town]");
  if (town){ lpState.mTown = town.dataset.lpTown; lpRenderView(); const body = t.closest(".lp-page").querySelector("[data-lp-body]"); if (body) body.scrollTop = 0; return; }
  const span = t.closest("button[data-lp-span]");
  if (span){ lpState.mSpan = span.dataset.lpSpan; lpRenderView(); return; }
  const row = t.closest("[data-lp-bot]");
  if (row){
    if (t.closest("#lpSide")) lpSelect(row.dataset.lpBot);
    else lpOpenBot(row.dataset.lpBot);
  }
}
function lpDot(b){ return '<i class="lp-dot" style="background:' + LP_CATS[lpCat(b)].color + '"></i>'; }
function lpWhere(b){
  if (b.town) return b.town;
  if (b.zone) return b.zone;
  return b.region != null ? b.region : "";
}
// ---- item icons ----
// tools/build_item_icons.py packs the client's item icons into item-icons.webp and writes item-icons.js
// (window.LP_ITEM_ICONS: the sheet layout and each item id's place on it). Without it an item shows its first letter.
function lpIconHtml(id, name, px){
  const size = px || 32;
  const L = window.LP_ITEM_ICONS;
  const n = (L && L.ids && id != null) ? L.ids[String(id)] : undefined;
  const box = 'width:' + size + 'px;height:' + size + 'px;';
  if (n == null) return '<span class="lp-ico lp-ico-none" style="' + box + 'font-size:' + Math.round(size * 0.45) + 'px" aria-hidden="true">' + escapeHtml(String(name || "?").replace(/^[^A-Za-z0-9]+/, "").charAt(0) || "?") + '</span>';
  const k = size / L.size;
  return '<span class="lp-ico" style="' + box + 'background-image:url(' + L.src + ');background-size:' + (L.cols * size) + 'px auto;background-position:-' + ((n % L.cols) * L.size * k) + 'px -' + (Math.floor(n / L.cols) * L.size * k) + 'px" aria-hidden="true"></span>';
}
function lpShort(n){
  n = Math.round(Number(n) || 0); // averages (adena per bot) come in with decimals: shown as whole numbers
  if (n >= 1e9) return (n / 1e9).toFixed(n >= 1e10 ? 0 : 1).replace(/\.0$/, "") + "B";
  if (n >= 1e6) return (n / 1e6).toFixed(n >= 1e7 ? 0 : 1).replace(/\.0$/, "") + "M";
  if (n >= 1e4) return Math.round(n / 1e3) + "k";
  return String(n);
}
const LP_GRADE_WORD = { D: "D-grade", C: "C-grade", B: "B-grade", A: "A-grade", S: "S-grade" };
// One item as an inventory cell: its icon, the stack count or the enchant on it, the grade in a corner, the rest on hover.
function lpSlotHtml(it, px){
  const name = String(it.item || it.name || ("Item " + it.id));
  const count = Number(it.count) || 0;
  const enchant = Number(it.enchant) || 0;
  const grade = LP_GRADE_WORD[String(it.grade)] ? String(it.grade) : "";
  const tip = name + (count > 1 ? " x " + count.toLocaleString() : "") + (grade ? " (" + LP_GRADE_WORD[grade] + ")" : "");
  return '<div class="lp-slot" title="' + escapeHtml(tip) + '">' + lpIconHtml(it.id, name, px || 32) +
    (count > 1 ? '<b class="lp-slot-n">' + lpShort(count) + '</b>' : '') +
    (enchant > 0 ? '<b class="lp-slot-e">+' + enchant + '</b>' : '') +
    (grade ? '<i class="lp-slot-g lp-g-' + grade + '">' + grade + '</i>' : '') + '</div>';
}
// The worn gear in paperdoll order, for the small icon strips in tables.
const LP_DOLL_ORDER = ["weapon", "shield", "head", "chest", "full armor", "legs", "gloves", "feet", "necklace", "earring", "ring", "cloak", "underwear", "other"];
function lpWorn(b){
  const worn = Array.isArray(b.equipment) ? b.equipment.slice() : [];
  return worn.sort((x, y) => LP_DOLL_ORDER.indexOf(String(x.slot)) - LP_DOLL_ORDER.indexOf(String(y.slot)));
}
function lpGearStripHtml(b, max){
  const worn = lpWorn(b).filter(w => String(w.slot) !== "other");
  if (!worn.length) return '<span class="lp-muted">' + escapeHtml(lpGear(b)) + '</span>';
  return '<span class="lp-strip">' + worn.slice(0, max || 12).map(w => '<span title="' + escapeHtml(String(w.slot) + ": " + String(w.item)) + '">' + lpIconHtml(w.id, w.item, 22) + '</span>').join('') + '</span>';
}
// The paperdoll: armor on the left, weapon and shield in the middle, jewelry on the right, like the game's own window.
const LP_DOLL = [
  ["head", "weapon", "necklace"],
  ["chest", "shield", "earring"],
  ["legs", "cloak", "earring"],
  ["gloves", "underwear", "ring"],
  ["feet", "other", "ring"]
];
function lpPaperdollHtml(b, compact){
  const left = lpWorn(b);
  const take = slot => {
    let i = left.findIndex(w => String(w.slot) === slot);
    if (i < 0 && slot === "chest") i = left.findIndex(w => String(w.slot) === "full armor");
    return i < 0 ? null : left.splice(i, 1)[0];
  };
  const cells = LP_DOLL.map(row => row.map(slot => {
    const w = take(slot);
    return w ? lpSlotHtml(w, 36) : '<div class="lp-slot lp-slot-empty" title="' + escapeHtml(slot) + ': empty"><span>' + escapeHtml(slot === "underwear" ? "under" : slot) + '</span></div>';
  }).join('')).join('');
  const extra = left.length ? '<div class="lp-grid">' + left.map(w => lpSlotHtml(w, 36)).join('') + '</div>' : '';
  // Beside the doll, the same pieces by name, so nothing needs a hover to read.
  const names = '<div class="lp-worn-list">' + lpWorn(b).map(w => '<div><span>' + escapeHtml(String(w.slot)) + '</span><b>' + escapeHtml(String(w.item)) +
    (Number(w.enchant) > 0 && String(w.item).indexOf("+" + w.enchant) < 0 ? ' +' + Number(w.enchant) : '') + '</b>' +
    (LP_GRADE_WORD[String(w.grade)] ? '<i class="lp-g-' + escapeHtml(String(w.grade)) + '">' + escapeHtml(String(w.grade)) + '</i>' : '') + '</div>').join('') + '</div>';
  return '<div class="lp-doll-wrap"><div><div class="lp-doll">' + cells + '</div>' + extra + '</div>' + (compact ? '' : names) + '</div>';
}
// A bag or warehouse as an icon grid, biggest stacks first, with the same items as a list underneath on request.
function lpItemsHtml(items, empty){
  if (!items.length) return '<p class="lp-muted">' + empty + '</p>';
  const sorted = items.slice().sort((a, b) => Number(b.count) - Number(a.count));
  return '<div class="lp-grid">' + sorted.map(i => lpSlotHtml(i, 32)).join('') + '</div>' +
    '<details class="lp-list"><summary>Show as a list (' + sorted.length + ')</summary><div class="lp-item-list">' +
    sorted.map(i => '<div>' + lpIconHtml(i.id, i.item, 20) + '<span>' + escapeHtml(String(i.item)) + '</span><b>' + lpNum(i.count) + '</b></div>').join('') + '</div></details>';
}
// ---- the map's roster ----
const LP_SORTS = {
  name:  { label: "Name",   cmp: (a, b) => String(a.name).localeCompare(String(b.name)) },
  level: { label: "Level",  cmp: (a, b) => (Number(b.level) - Number(a.level)) || ((Number(b.levelProgress) || 0) - (Number(a.levelProgress) || 0)) || String(a.name).localeCompare(String(b.name)) },
  cls:   { label: "Class",  cmp: (a, b) => lpClassName(a.classId).localeCompare(lpClassName(b.classId)) || (Number(b.level) - Number(a.level)) },
  gear:  { label: "Gear",   cmp: (a, b) => (lpGearScore(b) - lpGearScore(a)) || (Number(b.level) - Number(a.level)) },
  adena: { label: "Adena",  cmp: (a, b) => (Number(b.adena) || 0) - (Number(a.adena) || 0) },
  earned: { label: "Earned", cmp: (a, b) => (Number(b.adenaEarned) || 0) - (Number(a.adenaEarned) || 0) },
  income: { label: "Adena/h", cmp: (a, b) => (Number(b.incomeRate) || 0) - (Number(a.incomeRate) || 0) },
  kills: { label: "Kills",  cmp: (a, b) => (Number(b.kills) || 0) - (Number(a.kills) || 0) },
  where: { label: "Where",  cmp: (a, b) => String(lpWhere(a) || "~").localeCompare(String(lpWhere(b) || "~")) }
};
function lpSorted(list){
  const sort = LP_SORTS[lpState.sort] || LP_SORTS.level;
  const dir = lpState.sortDir < 0 ? -1 : 1;
  return list.slice().sort((a, b) => dir * sort.cmp(a, b));
}
const LP_ROSTER_LIMIT = 400;
function lpPickBarHtml(){
  if (lpHActive()) return ''; // a run's bots cannot be removed
  const picked = lpState.picked.size;
  return '<div class="lp-picked-bar">' +
    (picked ? '<span>' + picked + ' selected</span><button type="button" id="lpDeletePicked" class="btn btn-ghost lp-btn lp-danger">Delete selected</button><button type="button" id="lpClearPicked" class="btn btn-ghost lp-btn">Clear</button>'
            : '<button type="button" id="lpPickShown" class="btn btn-ghost lp-btn">Select all shown</button>') + '</div>';
}
function lpRosterHtml(byId){
  const list = lpState.cluster ? lpState.cluster.map(id => byId[id]).filter(Boolean) : lpFiltered();
  const rows = lpSorted(list);
  const head = lpState.cluster
    ? '<div class="lp-chip-row"><span class="lp-chip">' + rows.length + (rows.length === 1 ? ' bot' : ' bots') + ' in this circle <button type="button" id="lpClusterClose" title="Show all bots">&#215;</button></span></div>'
    : '';
  const sorts = '<div class="lp-seg">' + ["level", "name", "adena", "kills"].map(k => '<button type="button" data-lp-sort="' + k + '"' + (k === lpState.sort ? ' class="active"' : '') + '>' + LP_SORTS[k].label + '</button>').join('') + '</div>';
  if (!rows.length) return head + sorts + '<div class="lp-empty">' + (lpBots().length ? 'No bots match the filters.' : (lpHActive() ? 'No run loaded yet.' : 'No snapshot loaded yet.')) + '</div>';
  const shown = rows.slice(0, LP_ROSTER_LIMIT);
  return head + sorts + lpPickBarHtml() + '<div class="lp-roster">' + shown.map(b =>
    '<div class="lp-row' + (String(b.id) === String(lpState.selected) ? ' active' : '') + '" data-lp-bot="' + escapeHtml(String(b.id)) + '">' +
      (lpHActive() ? '' : '<input type="checkbox" class="lp-pick" data-lp-pick="' + escapeHtml(String(b.id)) + '"' + (lpState.picked.has(String(b.id)) ? ' checked' : '') + ' title="Select">') +
      lpDot(b) +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(b.name)) + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(lpClassName(b.classId)) + ' &#183; ' + escapeHtml(lpWhere(b) || lpActivity(b)) + '</div></div>' +
      (lpState.removing.has(String(b.id)) ? '<span class="lp-removing">removing</span>' : '') +
      '<div class="lp-row-lv">Lv ' + escapeHtml(String(b.level)) + '</div>' +
    '</div>').join('') + '</div>' +
    (rows.length > shown.length ? '<div class="lp-empty">Showing the first ' + LP_ROSTER_LIMIT + ' of ' + rows.length + '. Narrow the filters to see the rest.</div>' : '');
}
// ---- the Bots page: every shown bot in a sortable table, with its gear as icons ----
const LP_TABLE_LIMIT = 500;
function lpBotsTableHtml(){
  const rows = lpSorted(lpFiltered());
  if (!rows.length) return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9678;</div><strong>' + (lpBots().length ? 'No bots match the filters' : 'No snapshot loaded yet') + '</strong></div>';
  const th = (k, label, cls) => {
    const on = lpState.sort === k;
    return '<th class="' + (cls || '') + (on ? ' on' : '') + '" data-lp-sort="' + k + '" title="Sort by ' + escapeHtml(label.toLowerCase()) + '">' + label + (on ? (lpState.sortDir < 0 ? ' &#9650;' : ' &#9660;') : '') + '</th>';
  };
  const shown = rows.slice(0, LP_TABLE_LIMIT);
  return lpPickBarHtml() +
    '<div class="lp-table-wrap"><table class="lp-table"><thead><tr><th class="lp-c-pick"></th>' +
      th("name", "Name") + th("level", "Level", "n") + th("cls", "Class") + th("gear", "Gear") + th("adena", "Adena", "n") + th("earned", "Earned", "n") + th("income", "Adena/h", "n") + th("kills", "Kills", "n") + th("where", "Where") +
    '</tr></thead><tbody>' + shown.map(b => {
      const id = escapeHtml(String(b.id));
      const progress = Math.max(0, Math.min(100, Number(b.levelProgress) || 0));
      return '<tr data-lp-bot="' + id + '"' + (lpState.picked.has(String(b.id)) ? ' class="picked"' : '') + '>' +
        '<td class="lp-c-pick"><input type="checkbox" class="lp-pick" data-lp-pick="' + id + '"' + (lpState.picked.has(String(b.id)) ? ' checked' : '') + ' title="Select"></td>' +
        '<td><div class="lp-name-cell">' + lpDot(b) + '<div><b>' + escapeHtml(String(b.name)) + '</b>' +
          (lpState.removing.has(String(b.id)) ? ' <span class="lp-removing">removing</span>' : '') +
          '<small>' + escapeHtml(String(b.race)) + (b.clan ? ' &#183; ' + escapeHtml(String(b.clan)) : '') + '</small></div></div></td>' +
        '<td class="n"><b>' + escapeHtml(String(b.level)) + '</b><span class="lp-lvbar" title="' + progress + '% into the level"><i style="width:' + progress + '%"></i></span></td>' +
        '<td>' + escapeHtml(lpClassName(b.classId)) + '</td>' +
        '<td>' + lpGearStripHtml(b, 12) + '</td>' +
        '<td class="n">' + lpNum(b.adena) + '</td>' +
        '<td class="n">' + lpNum(b.adenaEarned) + '</td>' +
        '<td class="n">' + lpNum(b.incomeRate) + '</td>' +
        '<td class="n">' + lpNum(b.kills) + '</td>' +
        '<td><div class="lp-where">' + escapeHtml(lpWhere(b) || "-") + '<small>' + escapeHtml(lpActivity(b)) + '</small></div></td>' +
      '</tr>';
    }).join('') + '</tbody></table></div>' +
    (rows.length > shown.length ? '<div class="lp-empty">Showing the first ' + LP_TABLE_LIMIT + ' of ' + rows.length + '. Narrow the filters or sort to see others.</div>' : '');
}
// ---- the Clans page: the clan list beside the open clan ----
// Every living clan, and every real player's clan with a living bot in it. A bot member opens that bot.
const LP_CLAN_SORTS = {
  level:   { label: "Level",    cmp: (a, b) => (Number(b.level) - Number(a.level)) || (lpClanCount(b) - lpClanCount(a)) || String(a.name).localeCompare(String(b.name)) },
  members: { label: "Members",  cmp: (a, b) => (lpClanCount(b) - lpClanCount(a)) || String(a.name).localeCompare(String(b.name)) },
  treasury:{ label: "Treasury", cmp: (a, b) => (Number(b.treasury) || 0) - (Number(a.treasury) || 0) },
  name:    { label: "Name",     cmp: (a, b) => String(a.name).localeCompare(String(b.name)) }
};
function lpClanCount(c){ return Array.isArray(c.members) ? c.members.length : 0; }
function lpClans(){ return (lpState.data && Array.isArray(lpState.data.clans)) ? lpState.data.clans : null; }
function lpClansPageHtml(){
  const clans = lpClans();
  if (!clans) return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9873;</div><strong>No clans</strong>' + (lpState.data ? 'No clans in this snapshot. Living clans may be off (LivingClans in module.ini), or the server has not written one since the update.' : 'No snapshot loaded yet.') + '</div>';
  let open = lpState.clan != null ? clans.find(c => String(c.id) === String(lpState.clan)) : null;
  if (!open && clans.length){ open = clans.slice().sort(LP_CLAN_SORTS.level.cmp)[0]; lpState.clan = String(open.id); }
  return '<div class="lp-split"><div class="lp-split-list">' + lpClanListHtml(clans) + '</div><div class="lp-split-main">' +
    (open ? lpClanHtml(open) : '<div class="lp-empty">No clans yet. Living clans are founded by bots of level 10 and up.</div>') + '</div></div>';
}
function lpClanListHtml(clans){
  const sort = LP_CLAN_SORTS[lpState.clanSort] || LP_CLAN_SORTS.level;
  const sorts = '<div class="lp-seg">' + Object.keys(LP_CLAN_SORTS).map(k => '<button type="button" data-lp-clansort="' + k + '"' + (k === lpState.clanSort ? ' class="active"' : '') + '>' + LP_CLAN_SORTS[k].label + '</button>').join('') + '</div>';
  if (!clans.length) return sorts + '<div class="lp-empty">No clans yet.</div>';
  const living = clans.filter(c => c.living).length;
  return sorts + '<div class="lp-roster">' + clans.slice().sort(sort.cmp).map(c =>
    '<div class="lp-row' + (String(c.id) === String(lpState.clan) ? ' active' : '') + '" data-lp-clan="' + escapeHtml(String(c.id)) + '">' +
      '<div class="lp-avatar lp-clan-lv">' + escapeHtml(String(c.level)) + '<small>Lv</small></div>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(c.name)) + (c.living ? '' : ' <span class="lp-muted">(player clan)</span>') + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(String(c.leader || "")) + ' &#183; ' + lpNum(c.treasury) + ' adena</div></div>' +
      '<div class="lp-row-lv">' + lpClanCount(c) + ' / ' + escapeHtml(String(c.cap)) + '</div>' +
    '</div>').join('') + '</div>' +
    '<div class="lp-empty">' + living + ' living clan' + (living === 1 ? '' : 's') + ((clans.length > living) ? (', ' + (clans.length - living) + ' player clan' + (clans.length - living === 1 ? '' : 's') + ' with bots') : '') + '</div>';
}
const LP_CLAN_ROLES = { leader: "Leader", officer: "Officer", member: "Member", academy: "Academy" };
function lpTileHtml(label, value, sub){ return '<div class="lp-tile"><span>' + label + '</span><b>' + value + '</b>' + (sub ? '<small>' + sub + '</small>' : '') + '</div>'; }
function lpKvHtml(rows){ return '<dl class="lp-kv">' + rows.filter(r => r[1] != null && r[1] !== "" && r[1] !== "-").map(r => '<dt>' + escapeHtml(r[0]) + '</dt><dd>' + escapeHtml(String(r[1])) + '</dd>').join('') + '</dl>'; }
function lpClanHtml(c){
  const members = Array.isArray(c.members) ? c.members.slice() : [];
  const order = { leader: 0, officer: 1, member: 2, academy: 3 };
  members.sort((a, b) => ((order[a.role] ?? 9) - (order[b.role] ?? 9)) || (Number(b.level) - Number(a.level)) || String(a.name).localeCompare(String(b.name)));
  const online = members.filter(m => m.online).length;
  const roster = members.length ? '<div class="lp-roster">' + members.map(m => {
    const mood = (m.mood == null) ? '' : (m.moodWhy ? ('unhappy ' + m.mood + '/100, ' + m.moodWhy) : 'content');
    const joined = m.joined ? ('joined ' + new Date(Number(m.joined)).toLocaleDateString()) : '';
    const sub = [lpClassName(m.classId), Number(m.bot) > 0 ? (m.live ? 'bot, live' : 'bot') : 'player', joined, mood].filter(Boolean).join(' · ');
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
    (Number(c.leaderBot) > 0 ? '<div class="lp-card-actions"><button type="button" class="btn btn-ghost lp-btn" data-lp-bot="' + escapeHtml(String(c.leaderBot)) + '">Open the leader</button></div>' : '') +
    '<div class="lp-tiles">' +
      lpTileHtml("Members", members.length + ' / ' + escapeHtml(String(c.cap)), online + ' online') +
      lpTileHtml("Treasury", lpNum(c.treasury), Number(c.waiting) > 0 ? ('+' + lpNum(c.waiting) + ' waiting') : 'adena') +
      lpTileHtml("Reputation", lpNum(c.reputation)) +
    '</div>' +
    '<div class="lp-cols">' +
      '<div>' + lpClanGoalsHtml(c) + '<div class="lp-section"><h4>Clan</h4>' + lpKvHtml([
        ["Rolled size", c.size], ["Aims for level", c.ambition], ["Tithe", (c.tithe == null) ? null : (c.tithe + '%' + (c.titheSet ? ' (set by a module)' : ''))], ["Stance", c.stance], ["Alliance", c.ally], ["Crest set", c.crest]
      ]) + '</div></div>' +
      '<div><div class="lp-section"><h4>Members</h4>' + roster + '</div></div>' +
    '</div>' +
    lpClanLogHtml(c) +
  '</div>';
}
// A living clan's goals with their progress; a goal after an item shows the item's icon.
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
    const sub = [g.kind === 'craft' ? ('materials ' + (Number(g.progress) || 0) + ' / ' + need) : '', spent, waits, since].filter(Boolean).join(' · ');
    return '<div class="lp-row lp-row-full"' + (Number(g.forBot) > 0 ? ' data-lp-bot="' + escapeHtml(String(g.forBot)) + '"' : '') + '>' +
      (Number(g.item) > 0 ? lpIconHtml(g.item, g.text, 32) : '<span class="lp-goal-kind">' + escapeHtml((kinds[g.kind] || String(g.kind)).charAt(0)) + '</span>') +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(g.text)) + ' <span class="lp-muted">' + escapeHtml(kinds[g.kind] || String(g.kind)) + '</span></div>' +
      '<div class="lp-row-sub">' + escapeHtml(sub) + '</div>' +
      (g.kind === 'craft' ? '<span class="lp-lvbar lp-lvbar-wide"><i style="width:' + share + '%"></i></span>' : '') + '</div>' +
      (g.kind === 'craft' ? '<div class="lp-row-lv">' + share + '%</div>' : '') +
    '</div>';
  }).join('') + '</div>' : '<p class="lp-muted">No goals yet. The leader sets them on its next pass.</p>';
  return '<div class="lp-section"><h4>Goals</h4>' + list + '</div>';
}
// The clan's log, newest first.
function lpClanLogHtml(c){
  if (!c.living) return '';
  const log = Array.isArray(c.log) ? c.log.slice().reverse() : [];
  return '<div class="lp-section"><h4>Clan log</h4>' + (log.length
    ? '<ol class="lp-log">' + log.map(l => '<li><time>' + escapeHtml(new Date(Number(l.at)).toLocaleString()) + '</time>' + escapeHtml(String(l.text)) + '</li>').join('') + '</ol>'
    : '<p class="lp-muted">Nothing yet.</p>') + '</div>';
}
// Rankings: the top fifty of the shown bots by level (then progress into the level), adena held, adena earned
// hunting, adena an hour, gear grade, or kills. The adena rankings also show the money by grade (FPC-611).
const LP_RANKS = {
  level: { label: "Level", value: b => Number(b.level) || 0, tie: b => Number(b.levelProgress) || 0, show: b => "Lv " + b.level },
  adena: { label: "Adena", value: b => Number(b.adena) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.adena) || 0).toLocaleString() + " adena" },
  earned: { label: "Earned", value: b => Number(b.adenaEarned) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.adenaEarned) || 0).toLocaleString() + " earned" },
  income: { label: "Adena/h", value: b => Number(b.incomeRate) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.incomeRate) || 0).toLocaleString() + " an hour" },
  gear:  { label: "Gear", value: b => lpGearScore(b), tie: b => Number(b.level) || 0, show: b => lpGear(b) },
  kills: { label: "Kills", value: b => Number(b.kills) || 0, tie: b => Number(b.level) || 0, show: b => (Number(b.kills) || 0).toLocaleString() + " kills" }
};
function lpRankingsHtml(bots){
  const key = LP_RANKS[lpState.rank] ? lpState.rank : "level";
  const r = LP_RANKS[key];
  const top = bots.slice().sort((a, b) => (r.value(b) - r.value(a)) || (r.tie(b) - r.tie(a)) || String(a.name).localeCompare(String(b.name))).slice(0, 50);
  const tabs = '<div class="lp-seg">' + Object.keys(LP_RANKS).map(k => '<button type="button" data-lp-rank="' + k + '"' + (k === key ? ' class="active"' : '') + '>' + LP_RANKS[k].label + '</button>').join('') + '</div>';
  if (!top.length) return tabs + '<div class="lp-empty">No bots to rank.</div>';
  const byGrade = (key === "adena" || key === "earned" || key === "income") ? lpAdenaByGradeHtml(bots) : "";
  const podium = '<div class="lp-podium">' + top.slice(0, 3).map((b, i) =>
    '<div class="lp-podium-card top' + (i + 1) + '" data-lp-bot="' + escapeHtml(String(b.id)) + '">' +
      '<div class="lp-rank top' + (i + 1) + '">' + (i + 1) + '</div>' +
      '<div class="lp-podium-name">' + escapeHtml(String(b.name)) + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(String(b.race)) + ' ' + escapeHtml(lpClassName(b.classId)) + '</div>' +
      '<div class="lp-podium-value">' + escapeHtml(r.show(b)) + '</div>' + lpGearStripHtml(b, 12) +
    '</div>').join('') + '</div>';
  return tabs + byGrade + podium + '<div class="lp-roster">' + top.slice(3).map((b, i) =>
    '<div class="lp-row" data-lp-bot="' + escapeHtml(String(b.id)) + '">' +
      '<div class="lp-rank">' + (i + 4) + '</div>' +
      '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(b.name)) + '</div>' +
      '<div class="lp-row-sub">' + escapeHtml(String(b.race)) + ' ' + escapeHtml(lpClassName(b.classId)) + '</div></div>' +
      '<div class="lp-rank-gear">' + lpGearStripHtml(b, 12) + '</div>' +
      '<div class="lp-row-lv">' + escapeHtml(r.show(b)) + '</div>' +
    '</div>').join('') + '</div>' +
    '<div class="lp-empty">Top 50 of the bots the filters show.</div>';
}
// The grade a bot's level belongs to, as the grade shops and gear go by: the brackets for the adena by grade table.
const LP_LEVEL_GRADES = [
  { grade: "No grade", from: 1, to: 19 }, { grade: "D", from: 20, to: 39 }, { grade: "C", from: 40, to: 51 },
  { grade: "B", from: 52, to: 60 }, { grade: "A", from: 61, to: 75 }, { grade: "S", from: 76, to: 99 }
];
// Adena by grade (FPC-611): per level grade, how many of the shown bots there are, what they hold, what they earned
// hunting and earn an hour on average, and the top earner, so the adena rate can be judged grade by grade.
function lpAdenaByGradeHtml(bots){
  const avg = (list, key) => list.length ? Math.round(list.reduce((sum, b) => sum + (Number(b[key]) || 0), 0) / list.length) : 0;
  const rows = LP_LEVEL_GRADES.map(g => {
    const list = bots.filter(b => { const lv = Number(b.level) || 0; return lv >= g.from && lv <= g.to; });
    if (!list.length) return "";
    const top = list.reduce((best, b) => ((Number(b.incomeRate) || 0) > (Number(best.incomeRate) || 0) ? b : best), list[0]);
    const earning = list.filter(b => (Number(b.incomeRate) || 0) > 0);
    return '<tr><td><b>' + escapeHtml(g.grade) + '</b><small> Lv ' + g.from + '-' + (g.to >= 99 ? "80" : g.to) + '</small></td>' +
      '<td class="n">' + lpNum(list.length) + '</td>' +
      '<td class="n">' + lpNum(avg(list, "adena")) + '</td>' +
      '<td class="n">' + lpNum(avg(list, "adenaEarned")) + '</td>' +
      '<td class="n">' + lpNum(avg(earning, "incomeRate")) + '</td>' +
      '<td>' + ((Number(top.incomeRate) || 0) > 0 ? '<span data-lp-bot="' + escapeHtml(String(top.id)) + '">' + escapeHtml(String(top.name)) + '</span> <small>' + lpNum(top.incomeRate) + ' an hour</small>' : '-') + '</td></tr>';
  }).join('');
  if (!rows) return "";
  return '<div class="lp-table-wrap"><table class="lp-table"><thead><tr><th>Grade</th><th class="n">Bots</th><th class="n">Avg held</th><th class="n">Avg earned</th>' +
    '<th class="n" title="Average of the bots that have hunted, from their last stretch of hunting">Avg adena/h</th><th>Top earner</th></tr></thead><tbody>' + rows + '</tbody></table></div>';
}
// Overview: the whole population at a glance, how it splits, and the tools to make it smaller or start over.
function lpOverviewHtml(){
  const bots = lpBots();
  if (!bots.length) return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9678;</div><strong>No snapshot loaded yet</strong>' + escapeHtml(lpState.status.msg || "") + '</div>';
  const group = (keyOf) => { const m = {}; bots.forEach(b => { const k = keyOf(b); m[k] = (m[k] || 0) + 1; }); return m; };
  const bars = (title, counts, order, colorOf, labelOf, limit) => {
    const keys = (order || Object.keys(counts).sort((a, b) => counts[b] - counts[a])).slice(0, limit || 99);
    const max = Math.max(1, ...keys.map(k => counts[k] || 0));
    return '<div class="lp-card lp-section"><h4>' + title + '</h4>' + keys.map(k =>
      '<div class="lp-bar-row"><span class="lp-bar-label">' + escapeHtml(labelOf ? labelOf(k) : k) + '</span>' +
      '<span class="lp-bar-track"><span class="lp-bar-fill" style="width:' + Math.round(100 * (counts[k] || 0) / max) + '%;background:' + (colorOf ? colorOf(k) : 'var(--gold)') + '"></span></span>' +
      '<b>' + lpNum(counts[k] || 0) + '</b></div>').join('') + '</div>';
  };
  const band = b => { const l = Number(b.level) || 1; if (l < 10) return "1-9"; const lo = Math.floor(l / 10) * 10; return lo + "-" + (lo + 9); };
  const bandOrder = Object.keys(group(band)).sort((a, b) => parseInt(a, 10) - parseInt(b, 10));
  const sum = f => bots.reduce((s, b) => s + (Number(f(b)) || 0), 0);
  const clans = lpClans() || [];
  const tiles = '<div class="lp-tiles lp-tiles-wide">' +
    lpTileHtml("Bots", lpNum(bots.length), lpTargetSize() != null ? ('set to ' + lpNum(lpTargetSize())) : '') +
    lpTileHtml("Average level", (sum(b => b.level) / bots.length).toFixed(1), 'highest ' + Math.max(...bots.map(b => Number(b.level) || 0))) +
    lpTileHtml("Adena held", lpShort(sum(b => b.adena)), 'about ' + lpShort(sum(b => b.adena) / bots.length) + ' each') +
    lpTileHtml("Kills", lpShort(sum(b => b.kills)), lpShort(sum(b => b.deaths)) + ' deaths') +
    lpTileHtml("Clans", lpNum(clans.filter(c => c.living).length), 'living clans') +
    lpTileHtml("Live now", lpNum(bots.filter(b => b.hot).length), 'near a player') +
    '</div>';
  const top = bots.slice().sort(LP_SORTS.level.cmp).slice(0, 6);
  // The gear sits on its own line under the name: beside it, 8 icons left a narrow card almost no room for the name.
  const leaders = '<div class="lp-card lp-section"><h4>Highest level</h4><div class="lp-roster">' + top.map((b, i) =>
    '<div class="lp-row" data-lp-bot="' + escapeHtml(String(b.id)) + '"><div class="lp-rank' + (i < 3 ? ' top' + (i + 1) : '') + '">' + (i + 1) + '</div>' +
    '<div class="lp-row-main"><div class="lp-row-name">' + escapeHtml(String(b.name)) + '</div><div class="lp-row-sub">' + escapeHtml(lpClassName(b.classId)) + '</div>' +
    '<div class="lp-row-gear">' + lpGearStripHtml(b, 8) + '</div></div><div class="lp-row-lv">Lv ' + escapeHtml(String(b.level)) + '</div></div>').join('') + '</div>' +
    '<button type="button" class="btn btn-ghost lp-btn" data-go="__lp_rank">All rankings</button></div>';
  const all = bots.length;
  const manage = '<div class="lp-card lp-section"><h4>Number of bots</h4>' +
    '<p class="lp-muted">' + lpNum(all) + ' bots now' + (lpTargetSize() != null ? ', set to ' + lpNum(lpTargetSize()) : '') + '. To have fewer, pick a number: that many random bots are chosen for you to check before anything is removed.</p>' +
    '<div class="lp-reduce"><input id="lpReduceTo" type="number" min="0" max="' + all + '" placeholder="' + Math.max(0, all - 1) + '">' +
    '<button type="button" id="lpReduceGo" class="btn btn-ghost lp-btn lp-danger">Reduce</button></div>' +
    '<p class="lp-muted" style="margin-top:12px">Start over: delete every bot and wipe the market data. New bots are born until the population is full again.</p>' +
    '<button type="button" id="lpResetGo" class="btn btn-ghost lp-btn lp-danger">Reset population</button></div>';
  return tiles +
    '<div class="lp-ov-grid">' +
      bars("State", group(lpCat), Object.keys(LP_CATS), k => LP_CATS[k].color, k => LP_CATS[k].label) +
      bars("Level band", group(band), bandOrder) +
      bars("Race", group(b => String(b.race))) +
      bars("Doing now", group(lpActivity)) +
      bars("Class", group(b => lpClassName(b.classId)), null, null, null, 12) +
      leaders +
    '</div>' + manage;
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
    return;
  }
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
// An item name in a market table, with its icon.
function lpItemCell(id, name){ return '<span class="lp-item-cell">' + lpIconHtml(id, name, 22) + '<span>' + escapeHtml(String(name)) + '</span></span>'; }
function lpRenderMarket(el){
  if (!el) return;
  const keep = el.scrollTop;
  // The tables scroll on their own too: keep where each one was, unless another town or span is now shown.
  const scope = lpState.mTown + ":" + lpState.mSpan;
  const inner = (el.dataset.lpScope === scope) ? Array.from(el.querySelectorAll(".lp-mk-scroll"), box => box.scrollTop) : [];
  el.innerHTML = lpMarketHtml(lpState.market);
  el.dataset.lpScope = scope;
  el.querySelectorAll(".lp-mk-scroll").forEach((box, i) => { if (inner[i]) box.scrollTop = inner[i]; });
  el.scrollTop = keep;
  lpHEnsureEconomy(); // the economy history below the tables reads its file once, not on every refresh
}
function lpMarketHtml(m){
  if (!m || !m.server) return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9878;</div><strong>No market data</strong>' + escapeHtml(lpState.marketNote || "Waiting for the first market file.") + '</div>' + (lpHEconShown(false) ? lpHEconHtml() : '');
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
      '. The counters are saved and carry on after a restart.' +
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
      top.map(r => '<tr><td>' + lpItemCell(r.id, r.name) + '</td><td>' + escapeHtml(moveLabel[r.move] || r.move) + '</td><td class="n">' + lpNum(Number(r[countKey])) + '</td><td class="n">' + (Number(r[adenaKey]) ? lpAdena(r[adenaKey]) : "-") + '</td></tr>').join('') +
      '</tbody></table></div>' : '<p class="lp-muted">Nothing moved in the ' + spanWords + '.</p>') + '</div>';
  let extra = "";
  if (!lpState.mTown){
    const bands = Array.isArray(m.server.bands) ? m.server.bands : [];
    extra += '<div class="lp-section"><h4>Bots by level band</h4><table class="lp-mk-table"><thead><tr><th>Levels</th><th class="n">Bots</th><th class="n">Adena held</th><th class="n">Per bot</th>' +
      '<th class="n">In, ' + spanWords + '</th><th class="n">Out, ' + spanWords + '</th>' +
      '<th class="n" title="Bots whose weapon is below the grade their level allows, or who have none">Weapon below grade</th><th class="n" title="Bots whose chest armor is below the grade their level allows, or who have none">Chest below grade</th></tr></thead><tbody>' +
      bands.map(b => { const w = b[span] || {}; return '<tr><td>' + escapeHtml(String(b.band)) + '</td><td class="n">' + lpNum(b.bots || 0) + '</td><td class="n">' + lpAdena(b.adena) + '</td>' +
        '<td class="n">' + (b.bots ? lpAdena((b.adena || 0) / b.bots) : "-") + '</td><td class="n">' + lpAdena(w.in) + '</td><td class="n">' + lpAdena(w.out) + '</td>' +
        '<td class="n">' + lpBehind(b.weaponBehind, b.bots) + '</td><td class="n">' + lpBehind(b.armorBehind, b.bots) + '</td></tr>'; }).join('') +
      '</tbody></table></div>';
    extra += lpHealth(m, flows, money, span, spanWords);
    extra += lpBaseline(m, span, spanWords);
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
        offers.map(o => '<tr><td>' + lpItemCell(o.id, o.name) + '</td><td class="n">' + lpNum(Number(o.count)) + '</td><td class="n">' + (o.cap === undefined ? "-" : (Number(o.count) >= Number(o.cap) ? '<b>full</b> (' + lpNum(Number(o.cap)) + ')' : lpNum(Number(o.cap)))) + '</td><td class="n">' + lpAdena(o.value) + '</td>' +
          '<td class="n">' + lpAdena(Number(o.count) * Number(o.value)) + '</td><td class="n">' + lpAge(now - Number(o.since || now)) + '</td></tr>').join('') +
        '</tbody></table></div><p class="lp-muted">Longest waiting first. Value is what an NPC vendor would pay.</p>' : '<p class="lp-muted">Nothing on offer.</p>') + '</div>';
  }
  return head + tiles + '<div class="lp-mk-grid">' + flowTable(true) + flowTable(false) + '</div>' + extra + '<div class="lp-mk-grid">' + moveTable + topTable + '</div>' + lpHEconHtml();
}
// A count of bots out of a band, with its share ("12 (30%)"), or "-" for an empty band.
function lpBehind(count, bots){
  if (!bots) return "-";
  const n = Number(count) || 0;
  return lpNum(n) + ' (' + Math.round(100 * n / bots) + '%)';
}
// Economy health (FPC-542): is adena piling up? Bots of the same levels should hold about the same adena per bot from one
// day to the next; a band that keeps getting richer means more comes in from the game than leaves. The level band names
// follow EconomyLedger.BAND_NAMES.
const LP_BAND_NAMES = ["1-19 (no grade)", "20-39 (D)", "40-51 (C)", "52-60 (B)", "61-75 (A)", "76+ (S)"];
function lpHealth(m, flows, money, span, spanWords){
  const trend = Array.isArray((m.server || {}).trend) ? m.server.trend.filter(p => Array.isArray(p.bands) && p.bands.length) : [];
  const moneyFlows = money.flows || {};
  const ext = (income) => flows.filter(f => f.external && !!f.income === income).map(f => ({ f, v: Number(moneyFlows[f.key]) || 0 })).filter(r => r.v > 0).sort((a, b) => b.v - a.v);
  const ins = ext(true), outs = ext(false);
  const totalIn = ins.reduce((t, r) => t + r.v, 0), totalOut = outs.reduce((t, r) => t + r.v, 0);
  const now = Number(m.generatedAt) || Date.now(), since = Number(m.countingSince) || now;
  const hours = Math.max(1 / 60, Math.min(span === "hour" ? 1 : 24, (now - since) / 3600000));
  const all = Array.isArray((m.server || {}).trend) ? m.server.trend : [];
  const bots = all.length ? Number(all[all.length - 1].bots) || 0 : 0;
  const perBotHour = bots ? (totalIn - totalOut) / bots / hours : 0;
  const top = (rows, total) => rows.slice(0, 3).map(r => escapeHtml(r.f.label) + ' ' + Math.round(100 * r.v / Math.max(1, total)) + '%').join(', ') || 'none';
  let html = '<div class="lp-section"><h4>Economy health</h4>' +
    '<div class="lp-tiles lp-mk-tiles">' +
      '<div class="lp-tile" title="Adena the game paid the bots: drops, sales to NPCs and traders, quest rewards"><span>From the game, ' + spanWords + '</span><b>' + lpAdena(totalIn) + '</b></div>' +
      '<div class="lp-tile" title="Adena the bots paid the game: NPC shops, teleports, gear from nowhere, shot stalls"><span>Back to the game, ' + spanWords + '</span><b>' + lpAdena(totalOut) + '</b></div>' +
      '<div class="lp-tile"><span>Net per bot per hour</span><b>' + lpSigned(Math.round(perBotHour)) + '</b></div>' +
    '</div>' +
    '<p class="lp-muted">Biggest faucets: ' + top(ins, totalIn) + '. Biggest drains: ' + top(outs, totalOut) + '.</p>';
  if (trend.length){
    const last = trend[trend.length - 1];
    const back = (hoursBack) => { let found = null; for (const p of trend) { if (Number(p.at) <= Number(last.at) - hoursBack * 3600000) found = p; } return found; };
    const p6 = back(6), p24 = back(24);
    const per = (p, i) => { const b = p && p.bands[i]; return (b && Number(b.bots)) ? Number(b.adena) / Number(b.bots) : null; };
    const cell = (v) => v === null ? "-" : lpAdena(Math.round(v));
    const change = (a, b) => (a === null || b === null || !b) ? "-" : ((a >= b ? "+" : "") + Math.round(100 * (a - b) / b) + '%');
    html += '<table class="lp-mk-table"><thead><tr><th>Levels</th><th class="n">Bots</th><th class="n">Adena per bot now</th><th class="n">6 hours ago</th><th class="n">24 hours ago</th><th class="n">Change in 24 hours</th></tr></thead><tbody>' +
      last.bands.map((b, i) => Number(b.bots) ? '<tr><td>' + escapeHtml(LP_BAND_NAMES[i] || String(i)) + '</td><td class="n">' + lpNum(Number(b.bots)) + '</td><td class="n">' + cell(per(last, i)) + '</td><td class="n">' + cell(per(p6, i)) + '</td><td class="n">' + cell(per(p24, i)) + '</td><td class="n">' + change(per(last, i), per(p24, i)) + '</td></tr>' : '').join('') +
      '</tbody></table>' +
      '<p class="lp-muted">Bots of the same levels should hold about the same adena from one day to the next. A band that keeps getting richer day after day means more adena comes in from the game than leaves: lower the biggest faucet (the adena drop rate, TraderPricePercent, UnsoldListingPricePercent). A band that keeps getting poorer means the drains are too big. Bots moving up into a band bring their adena with them, so read it over a few days.</p>';
  } else {
    html += '<p class="lp-muted">Adena per level band shows after the first hourly point with bands is taken (within a minute of the server starting on this version).</p>';
  }
  return html + '</div>';
}
// The shop economy baseline (FPC-536): adena bots paid that nobody received, and the hourly trend of what the bots hold
// and how many wear gear below their grade. Later phases are measured against it.
function lpBaseline(m, span, spanWords){
  const all = Array.isArray(m.vanishKinds) ? m.vanishKinds : [];
  const kinds = all.filter(k => k.vanish !== false);
  const sales = all.filter(k => k.vanish === false);
  const vanished = ((m.server || {}).vanished || {})[span] || {};
  const trend = (Array.isArray((m.server || {}).trend) ? m.server.trend : []).slice(-24).reverse();
  let html = '<div class="lp-section"><h4>Shop economy baseline</h4>' +
    '<table class="lp-mk-table"><thead><tr><th>Paid by bots, received by nobody</th><th class="n">Adena, ' + spanWords + '</th></tr></thead><tbody>' +
    kinds.map(k => '<tr><td>' + escapeHtml(k.label) + '</td><td class="n">' + lpAdena(Number(vanished[k.key]) || 0) + '</td></tr>').join('') +
    '</tbody></table><p class="lp-muted">This adena is already in the money out table (Gear). It is shown here because the shop economy work turns these payments into trades between bots.</p>';
  html += trend.length ? '<table class="lp-mk-table"><thead><tr><th>Hour</th><th class="n">Bots</th><th class="n">Adena held</th><th class="n">Change</th><th class="n">Weapon below grade</th><th class="n">Chest below grade</th></tr></thead><tbody>' +
    trend.map((p, i) => { const prev = trend[i + 1]; return '<tr><td>' + escapeHtml(new Date(Number(p.at)).toLocaleString()) + '</td><td class="n">' + lpNum(p.bots || 0) + '</td><td class="n">' + lpAdena(p.adena) + '</td>' +
      '<td class="n">' + (prev ? lpSigned((Number(p.adena) || 0) - (Number(prev.adena) || 0)) : "-") + '</td><td class="n">' + lpBehind(p.weaponBehind, p.bots) + '</td><td class="n">' + lpBehind(p.armorBehind, p.bots) + '</td></tr>'; }).join('') +
    '</tbody></table><p class="lp-muted">One line per hour, newest first, the last 24 of the week kept. Change is what all bots hold now against the hour before: money made minus money gone, wherever it went.</p>'
    : '<p class="lp-muted">No hourly points yet: the first one is taken within a minute of the server starting.</p>';
  if (sales.length){
    // FPC-539: what hunters' own loot brought them, by who bought it.
    html += '<table class="lp-mk-table"><thead><tr><th>Hunters\' loot sold</th><th class="n">Adena, ' + spanWords + '</th></tr></thead><tbody>' +
      sales.map(k => '<tr><td>' + escapeHtml(k.label) + '</td><td class="n">' + lpAdena(Number(vanished[k.key]) || 0) + '</td></tr>').join('') +
      '</tbody></table><p class="lp-muted">Paid to the hunters whose listings sold. Only with HuntersOwnLoot or BuyOrders on.</p>';
  }
  const mp = m.marketPrices;
  if (mp){
    // FPC-538: the prices the market moved off today's price, the furthest first.
    const items = Array.isArray(mp.items) ? mp.items : [];
    const next = Number(mp.reviewedAt) ? Number(mp.reviewedAt) + Number(mp.reviewHours || 6) * 3600000 : 0;
    html += '<h4>Market prices' + (mp.on ? '' : ' (off)') + '</h4><p class="lp-muted">' + lpNum(mp.moved || 0) + ' item(s) off today\'s price, ' + lpNum(mp.stepPercent || 0) + '% a step every ' + lpNum(mp.reviewHours || 0) + ' living hours.' +
      (next ? ' Next review in about ' + lpAge(Math.max(0, next - Number(m.generatedAt || Date.now()))) + ' of living time.' : '') + '</p>' +
      (items.length ? '<div class="lp-mk-scroll"><table class="lp-mk-table"><thead><tr><th>Item</th><th class="n">Today\'s price</th><th class="n">Market price</th><th class="n">Change</th><th>Last move</th></tr></thead><tbody>' +
        items.map(r => '<tr><td>' + lpItemCell(r.item, r.name) + '</td><td class="n">' + lpAdena(r.base) + '</td><td class="n">' + lpAdena(r.price) + '</td><td class="n">' + ((Number(r.factor) >= 1 ? '+' : '') + Math.round(100 * (Number(r.factor) - 1)) + '%') + '</td><td>' + (Number(r.moved) > 0 ? '&#9650; up' : Number(r.moved) < 0 ? '&#9660; down' : '-') + '</td></tr>').join('') +
        '</tbody></table></div><p class="lp-muted">Prices bots pay for town stock. Player stores move by the same change on top of their own pricing.</p>'
        : '<p class="lp-muted">No price has moved yet.</p>');
  }
  const st = m.stalls;
  if (st && (st.on || (Array.isArray(st.towns) && st.towns.length))){
    // FPC-593: the bot stalls standing in each town, against the town's caps.
    const towns = Array.isArray(st.towns) ? st.towns : [];
    const total = towns.reduce((n, t) => n + (Number(t.sell) || 0) + (Number(t.buy) || 0) + (Number(t.trader) || 0), 0);
    html += '<h4>Bot stalls' + (st.on ? '' : ' (off)') + '</h4><p class="lp-muted">' + lpNum(total) + ' stall(s) standing.</p>' +
      (towns.length ? '<table class="lp-mk-table"><thead><tr><th>Town</th><th class="n">Selling</th><th class="n">Buying</th><th class="n">Town trader</th></tr></thead><tbody>' +
        towns.map(t => '<tr><td>' + escapeHtml(String(t.town)) + '</td><td class="n">' + lpNum(Number(t.sell) || 0) + ' / ' + lpNum(Number(t.capSell) || 0) + '</td><td class="n">' + lpNum(Number(t.buy) || 0) + ' / ' + lpNum(Number(t.capBuy) || 0) + '</td><td class="n">' + lpNum(Number(t.trader) || 0) + ' / ' + lpNum(Number(t.capTrader) || 0) + '</td></tr>').join('') +
        '</tbody></table><p class="lp-muted">Standing against the most allowed (BotStallTowns). A town shows only as many as it has bots with goods or buy orders there.</p>'
        : '<p class="lp-muted">No stall is standing yet: they go up within a minute of the stock or the orders changing.</p>');
  }
  const bo = m.buyOrders;
  if (bo){
    const orders = Array.isArray(bo.orders) ? bo.orders : [];
    const refines = Array.isArray(bo.refines) ? bo.refines : [];
    html += '<h4>Buy orders' + (bo.on ? '' : ' (off)') + '</h4><p class="lp-muted">' + lpNum(bo.open || 0) + ' open, holding ' + lpAdena(bo.locked) + ' adena.</p>' +
      (orders.length < Number(bo.open || 0) ? '<p class="lp-muted">Showing the ' + lpNum(orders.length) + ' that hold the most adena.</p>' : '') +
      (orders.length ? '<div class="lp-mk-scroll"><table class="lp-mk-table"><thead><tr><th>Item</th><th class="n">Still wanted</th><th class="n">Price each</th><th class="n">Held</th><th>Town</th><th>Buyer</th><th class="n">Runs out in</th></tr></thead><tbody>' +
        orders.map(o => '<tr><td>' + lpItemCell(o.item, o.name) + '</td><td class="n">' + lpNum(Number(o.count)) + '</td><td class="n">' + lpAdena(o.price) + '</td><td class="n">' + lpAdena(Number(o.count) * Number(o.price)) + '</td>' +
          '<td>' + escapeHtml(String(o.town)) + '</td><td>' + escapeHtml(String(o.buyer)) + '</td><td class="n">' + lpAge(Math.max(0, Number(o.expires) - Number(m.generatedAt || Date.now()))) + '</td></tr>').join('') +
        '</tbody></table></div>' : '') +
      (refines.length ? '<table class="lp-mk-table"><thead><tr><th>Refining for</th><th class="n">Count</th><th>Town</th><th>Crafter</th></tr></thead><tbody>' +
        refines.map(r => '<tr><td>' + lpItemCell(r.item, r.name) + '</td><td class="n">' + lpNum(Number(r.count)) + '</td><td>' + escapeHtml(String(r.town)) + '</td><td>' + escapeHtml(String(r.crafter)) + '</td></tr>').join('') +
        '</tbody></table>' : '');
  }
  return html + '</div>';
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
// The request waiting for the server: {} when there is none, or null (after a toast) when the file is there but cannot be read.
// Such a file is left alone, never overwritten as if it were empty: the server takes it whole on its next tick.
async function lpReadRequestFile(dir){
  let text;
  try{ text = await (await (await dir.getFileHandle(LP_REQ_FILE)).getFile()).text(); }
  catch(err){
    if (err && err.name === "NotFoundError") return {};
    toast("Could not read " + LP_REQ_FILE + " (" + (err && err.message) + "); nothing was written. Try again in a moment.", true);
    return null;
  }
  if (!text.trim()) return {};
  try{ const req = JSON.parse(text); if (req && typeof req === "object" && !Array.isArray(req)) return req; }catch(_){ /* below */ }
  toast(LP_REQ_FILE + " holds something this page cannot read, so it was left as it is. Wait for the server to take it (or delete it), then try again.", true);
  return null;
}
async function lpWriteRequest(bots, populationSize, reset, custom){
  const dir = lpState.logDir;
  if (!dir){ toast("Open your game folder first (top of the page), so the monitor can reach the server's log folder.", true); return false; }
  const old = await lpReadRequestFile(dir);
  if (!old) return false;
  const req = { remove: [] };
  if (Array.isArray(old.remove)) req.remove = old.remove;
  if (old.populationSize != null) req.populationSize = old.populationSize;
  if (old.resetPopulation === true) req.resetPopulation = true;
  if (Array.isArray(old.give)){ req.give = old.give; await lpDropAnsweredGives(dir, req); } // gifts still waiting for the server
  if (Array.isArray(old.describe)) req.describe = old.describe; // and the bots a Give item picker asked about
  if (Array.isArray(old.custom)) req.custom = old.custom; // custom bot changes still waiting for the server
  const have = new Set(req.remove.map(r => String(r.id)));
  bots.forEach(b => { if (!have.has(String(b.id))) req.remove.push({ id: Number(b.id), name: String(b.name) }); });
  if (populationSize != null) req.populationSize = populationSize;
  if (reset) req.resetPopulation = true;
  if (custom) req.custom = (req.custom || []).concat(custom);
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
  lpRenderView();
}
function lpRemoveListHtml(bots){
  return '<ol class="lp-remove-list">' + bots.slice().sort((a, b) => Number(b.level) - Number(a.level)).map(b =>
    '<li>' + escapeHtml(String(b.name)) + ' &#183; Lv ' + escapeHtml(String(b.level)) + ' ' + escapeHtml(lpClassName(b.classId)) + '</li>').join('') + '</ol>';
}
function lpConfirmRemove(bots){
  const custom = bots.filter(b => lpCustomBotIds().has(String(b.id)));
  if (custom.length) toast(custom.map(b => b.name).join(", ") + (custom.length === 1 ? " is a custom bot" : " are custom bots") + ": switch the design off on the Custom bots page instead.", true);
  bots = bots.filter(b => !lpState.removing.has(String(b.id)) && !lpCustomBotIds().has(String(b.id)));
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
        lpRenderView();
      })();
    }, "Reset everything");
}
function lpConfirmReduce(){
  const all = lpBots().filter(b => !lpState.removing.has(String(b.id)) && !lpCustomBotIds().has(String(b.id))); // custom bots never retire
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
        lpRenderView();
      })();
    }, "Delete");
}
// The bot's head: level badge in its state colour, name, race and class, state.
function lpBotHeadHtml(b){
  const cat = LP_CATS[lpCat(b)];
  const progress = Math.max(0, Math.min(100, Number(b.levelProgress) || 0));
  return '<div class="lp-card-head">' +
    '<div class="lp-avatar" style="border-color:' + cat.color + '">' + escapeHtml(String(b.level)) + '<small>Lv</small></div>' +
    '<div class="lp-card-id"><h3>' + escapeHtml(String(b.name)) + '</h3><div>' + (b.race == null ? '' : escapeHtml(String(b.race)) + ' &#183; ') + escapeHtml(lpClassName(b.classId)) +
      (b.clan ? ' &#183; ' + escapeHtml(String(b.clan)) : '') + '</div>' +
      '<span class="lp-pill" style="color:' + cat.color + ';border-color:' + cat.color + '">' + escapeHtml(cat.label) + '</span>' +
      (b.levelProgress != null ? '<span class="lp-lvbar lp-lvbar-wide" title="' + progress + '% into level ' + escapeHtml(String(b.level)) + '"><i style="width:' + progress + '%"></i></span>' : '') +
    '</div>' +
  '</div>';
}
function lpBotTilesHtml(b){
  return '<div class="lp-tiles">' +
    lpTileHtml("Adena", lpNum(b.adena)) + lpTileHtml("Kills", lpNum(b.kills)) + lpTileHtml("Deaths", lpNum(b.deaths)) +
    lpTileHtml("Adena earned", lpNum(b.adenaEarned)) + lpTileHtml("To next level", (b.levelProgress == null) ? "-" : (b.levelProgress + "%")) +
    lpTileHtml("SP", lpNum(b.sp), (b.skills == null || Number(b.skills) < 0) ? '' : (lpNum(b.skills) + ' skills')) +
  '</div>';
}
function lpNowHtml(b){
  const quest = b.classQuest ? String(b.classQuest).toLowerCase().replace(/_/g, " ") : null;
  return '<div class="lp-section"><h4>Now</h4>' + lpKvHtml([
    ["Doing", lpActivity(b)], ["Goal", b.goal], ["Hunting ground", b.zone], ["Town", b.town], ["Class change", quest]
  ]) + '</div>';
}
function lpDecisionsHtml(b, max){
  const decisions = Array.isArray(b.decisions) ? b.decisions : [];
  const list = max ? decisions.slice(0, max) : decisions;
  return '<div class="lp-section"><h4>Recent decisions</h4>' + (list.length
    ? '<ol class="lp-log">' + list.map(d => '<li><time>' + escapeHtml(d.sim ? String(d.sim) + ' sim' : new Date(Number(d.t)).toLocaleString()) + '</time>' + escapeHtml(String(d.m)) + '</li>').join('') + '</ol>'
    : '<p class="lp-muted">No decisions recorded yet.</p>') + '</div>';
}
function lpGearSectionHtml(b, compact){
  const worn = Array.isArray(b.equipment) ? b.equipment : null;
  return '<div class="lp-section"><h4>Equipment</h4><p class="lp-gear-grade">' + escapeHtml(lpGear(b)) + '</p>' +
    (worn ? (worn.length ? lpPaperdollHtml(b, compact) : '<p class="lp-muted">Nothing equipped.</p>') : '<p class="lp-muted">No item list for this bot.</p>') + '</div>';
}
// The map's side panel: the picked bot in short, with a way to its full page.
function lpSideCardHtml(b){
  if (!b){
    return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9678;</div><strong>No bot selected</strong>' +
      '<p>Click a bot on the map or in the Roster to see what it is doing and why.</p></div>';
  }
  const history = lpHActive();
  if (history) lpHistDecorate(b);
  return '<div class="lp-card">' + lpBotHeadHtml(b) +
    '<div class="lp-card-actions">' + (history ? '<button type="button" data-lp-act="why" class="btn btn-primary lp-btn">Why: its decisions</button>' : '<button type="button" data-lp-act="open" class="btn btn-primary lp-btn">Open bot page</button>') +
      (lpState.cluster || lpFiltered().length ? '<button type="button" id="lpBackToRoster" class="btn btn-ghost lp-btn">Back to roster</button>' : '') +
      (history ? '' : lpGiveButtonHtml(b)) + '</div>' + // a replayed bot is a row of a run, not a bot to give to
    lpBotTilesHtml(b) + lpNowHtml(b) + lpGearSectionHtml(b, true) + lpDecisionsHtml(b, 5) +
  '</div>';
}
// The Bot page: everything the snapshot knows about one bot, laid out like the game's own windows.
function lpBotPageHtml(b){
  if (!b){
    return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#9678;</div><strong>No bot open</strong>' +
      '<p>' + (lpState.selected != null && lpBots().length ? 'This bot is not in the snapshot any more.' : 'Pick a bot on the Bots page, the map, the rankings or a clan.') + '</p>' +
      '<button type="button" class="btn btn-ghost lp-btn" data-go="__lp_bots">Go to Bots</button></div>';
  }
  const removing = lpState.removing.has(String(b.id));
  return '<div class="lp-card lp-bot-top">' + lpBotHeadHtml(b) +
      '<div class="lp-card-actions">' +
        '<button type="button" data-lp-act="back" class="btn btn-ghost lp-btn">&#8592; Back</button>' +
        '<button type="button" data-lp-act="map" class="btn btn-ghost lp-btn">Show on map</button>' +
        lpGiveButtonHtml(b) +
        (removing ? '<span class="lp-removing">Being removed</span>' : '<button type="button" id="lpDeleteBot" class="btn btn-ghost lp-btn lp-danger">Delete bot</button>') +
      '</div>' + lpBotTilesHtml(b) +
    '</div>' +
    '<div class="lp-cols">' +
      '<div class="lp-card">' + lpGearSectionHtml(b) +
        (Array.isArray(b.carried) ? '<div class="lp-section"><h4>Bag</h4>' + lpItemsHtml(b.carried, "Nothing in its bag.") +
          (Number(b.itemsWorth) > 0 ? '<p class="lp-muted">What it does not keep sells for about ' + lpNum(b.itemsWorth) + ' adena in town.</p>' : '') + '</div>' : '') +
        (Array.isArray(b.warehouse) ? '<div class="lp-section"><h4>Warehouse</h4>' + lpItemsHtml(b.warehouse, "Its warehouse is empty.") + '</div>' : '') +
      '</div>' +
      '<div class="lp-card">' + lpNowHtml(b) +
        '<div class="lp-section"><h4>Supplies</h4>' + lpKvHtml([
          ["Soulshots", lpNum(b.soulshots)], ["Potions", lpNum(b.potions) + lpPotionKinds(b.potionKinds)], ["Arrows", Number(b.arrows) > 0 ? lpNum(b.arrows) : null], ["Party", Number(b.party) > 0 ? ("with other bots (#" + b.party + ")") : null], ["Crafts", b.craftTrade ? ({ shots: "shots", gear: "gear", both: "shots and gear" }[b.craftTrade] || b.craftTrade) : null], ["Scrolls of Escape", lpNum(b.escapes)], ["Loot to sell", Number(b.loot) > 0 ? lpNum(b.loot) : null]
        ]) + '</div>' +
        '<div class="lp-section"><h4>Clan and personality</h4>' + lpKvHtml([
          ["Clan", b.clan || (Number(b.clanId) > 0 ? ("#" + b.clanId) : "none")],
          ["Clan mood", (b.clanMood == null) ? null : (b.clanMoodWhy ? ("unhappy " + b.clanMood + "/100, " + b.clanMoodWhy) : "content")]
        ]) + lpTraitsHtml(b.traits) + lpPartnersHtml(b.partners) + '</div>' +
        lpDecisionsHtml(b) +
        '<p class="lp-muted lp-pos">Position ' + (b.x != null ? lpNum(b.x) + ", " + lpNum(b.y) + ", " + lpNum(b.z) : "-") + ' &#183; id ' + escapeHtml(String(b.id)) + '</p>' +
      '</div>' +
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
  lpHistDrawTrail(ctx);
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
  sec.innerHTML =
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


// ---- custom bots ----
// Designs live in the module's own file (LivingPopulation-custombots.txt next to the snapshot). This page reads them from the
// snapshot ("customBots") and sends every change through the request file, so the module checks it by the same rules as the
// GM command (.livingpop create ...) and the Community Board. The form copies the Friends (crafted companions) form.
const LP_CB_RACES = [
  ["Human", [0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,88,89,90,91,92,93,94,95,96,97,98]],
  ["Elf", [18,19,20,21,22,23,24,25,26,27,28,29,30,99,100,101,102,103,104,105]],
  ["DarkElf", [31,32,33,34,35,36,37,38,39,40,41,42,43,106,107,108,109,110,111,112]],
  ["Orc", [44,45,46,47,48,49,50,51,52,113,114,115,116]],
  ["Dwarf", [53,54,55,56,57,117,118]]
];
// A class path ends at a third class (88-118): a path that stops earlier would leave the bot due for a class change it never takes.
function lpCustomFinals(ids){ return ids.filter(id => id >= 88); }
function lpCustom(){ return (lpState.data && lpState.data.customBots) || { designs: [], towns: [], log: [] }; }
function lpCustomBotIds(){ return new Set(lpCustom().designs.filter(d => d.botId).map(d => String(d.botId))); }
function lpCustomRaceOf(cls){ const r = LP_CB_RACES.find(([, ids]) => ids.indexOf(Number(cls)) >= 0); return r ? r[0] : ""; }
function lpCustomFormHtml(){
  const sel = (id, opts) => '<select id="' + id + '">' + opts.map(o => '<option>' + o + '</option>').join('') + '</select>';
  const classes = LP_CB_RACES.map(([race, ids]) => '<optgroup label="' + race + '">' + lpCustomFinals(ids).map(id => '<option value="' + id + '"' + (id === 88 ? ' selected' : '') + '>' + escapeHtml(lpClassName(id)) + '</option>').join('') + '</optgroup>').join('');
  return '<div class="lp-card lp-section" id="cb_form"><h4 id="cb_title">New custom bot</h4>' +
    '<div class="muted" style="margin-bottom:6px">Design a Living Population bot of your own. It lives in the world like any bot, counts toward the number of bots ' +
    '(it takes the place of a random bot, never on top; designs beyond the number of bots wait in line), dies and comes back, and never retires. ' +
    'A new design is saved switched off: switch it on to have it born. A population reset switches every design off (kept). The server checks each change on its next tick; the result shows in the log below.</div>' +
    '<label>bot name</label><input id="cb_name" placeholder="e.g. Halvard (1-16 letters/digits)" />' +
    '<label>race / class path (its third class; the race follows from it)</label><select id="cb_class">' + classes + '</select>' +
    '<div class="row">' +
      '<div><label>starting level (1-80)</label><input id="cb_level" type="number" min="1" max="80" value="1" /></div>' +
      '<div><label>sex</label><select id="cb_sex"><option value="m">male</option><option value="f">female</option></select></div>' +
    '</div>' +
    '<div class="row">' +
      '<div><label>face</label>' + sel("cb_face", [0, 1, 2]) + '</div>' +
      '<div><label>hair style (male 0-4, female 0-6)</label>' + sel("cb_hairStyle", [0, 1, 2, 3, 4, 5, 6]) + '</div>' +
      '<div><label>hair color</label>' + sel("cb_hairColor", [0, 1, 2, 3]) + '</div>' +
    '</div>' +
    '<div class="row">' +
      '<div><label>playstyle: adena lean (0 experience only, 100 adena most)</label><input id="cb_greed" type="number" min="0" max="100" value="50" /></div>' +
      '<div><label>home town (where it is born)</label><select id="cb_town"><option value="">its race\'s starting village</option></select></div>' +
    '</div>' +
    '<div class="muted" style="margin:4px 0;font-size:11px">The starting level only counts at birth (and when a switched-off design is switched back on): editing it later does not change a bot that lives. ' +
    'Race, sex and class path lock once the bot is born. Name, look, playstyle and home town can change any time; a bot that is live near a player takes the change when it goes cold (a new home town: it moves there between fights).</div>' +
    '<div class="row" style="margin-top:8px"><button type="button" id="cb_add" class="btn btn-ghost lp-btn" style="flex:1">+ Add custom bot</button>' +
    '<button type="button" id="cb_cancel" class="btn btn-ghost lp-btn" style="display:none">Cancel edit</button></div></div>';
}
// Fill the home town list from the snapshot, unless the user is on it.
function lpCustomTowns(root){
  const el = root.querySelector("#cb_town");
  if (!el || el === document.activeElement) return;
  const towns = lpCustom().towns || [];
  if (el.options.length === towns.length + 1) return;
  const keep = el.value;
  el.innerHTML = '<option value="">its race\'s starting village</option>' + towns.map(t => '<option value="' + escapeHtml(t) + '">' + escapeHtml(t) + '</option>').join('');
  lpCustomTownOption(el, keep);
  el.value = keep;
}
// A design's town the list does not hold (towns not loaded yet) stays selectable, so saving an edit never changes the home town by accident.
function lpCustomTownOption(el, town){
  if (!town || Array.prototype.some.call(el.options, o => o.value === town)) return;
  const o = document.createElement("option");
  o.value = town; o.textContent = town;
  el.appendChild(o);
}
function lpCustomListHtml(){
  const c = lpCustom();
  const rows = c.designs.map(d =>
    '<tr><td><b>' + escapeHtml(d.name) + '</b>' + (d.account ? ' <span class="muted">(board: ' + escapeHtml(d.account) + ')</span>' : '') + '</td>' +
    '<td>' + escapeHtml(d.race) + ' ' + (d.sex === "f" ? "female" : "male") + ', ' + escapeHtml(d.className) + '</td>' +
    '<td class="n">' + escapeHtml(String(d.startLevel)) + '</td>' +
    '<td>' + escapeHtml(d.state) + (d.pending ? ' <span class="muted">(edit waits until it is cold)</span>' : '') + (d.rehome && d.state.indexOf("moving home") < 0 ? ' <span class="muted">(moves home when it is cold)</span>' : '') + '</td>' +
    '<td>' + (d.deleted ? '' : '<button type="button" class="btn btn-ghost lp-btn" data-cb-act="' + (d.enabled ? 'off' : 'on') + '" data-cb-name="' + escapeHtml(d.name) + '">' + (d.enabled ? 'Switch off' : 'Switch on') + '</button> ' +
    '<button type="button" class="btn btn-ghost lp-btn" data-cb-act="edit" data-cb-name="' + escapeHtml(d.name) + '">Edit</button> ' +
    '<button type="button" class="btn btn-ghost lp-btn lp-danger" data-cb-act="delete" data-cb-name="' + escapeHtml(d.name) + '">Delete</button>') + '</td></tr>').join('');
  const live = c.designs.some(d => !d.deleted);
  const tools = '<div class="cb-tools"><button type="button" id="cb_imp" class="btn btn-ghost lp-btn" title="Create or change many bots from a JSON or text file">Import bots</button>' +
    '<button type="button" id="cb_exp" class="btn btn-ghost lp-btn"' + (live ? '' : ' disabled') + ' title="Save the designs as a file in the import format">Export bots</button>' +
    '<button type="button" id="cb_example" class="btn btn-ghost lp-btn" title="Download a small example file">Example file</button>' +
    '<button type="button" id="cb_guide" class="btn btn-ghost lp-btn" title="What a file holds">?</button></div>';
  return '<div class="lp-card lp-section"><div class="cb-head"><h4>Designs</h4>' + tools + '</div>' + (lpState.cbGuide ? lpCbGuideHtml() : '') + lpCbPreviewHtml() + (rows ? '<table class="lp-table"><tr><th>Name</th><th>Race and class path</th><th>Start level</th><th>State</th><th></th></tr>' + rows + '</table>' : '<div class="muted">No custom bots yet.</div>') + '</div>' +
    '<div class="lp-card lp-section"><h4>Log</h4>' + ((c.log || []).length ? '<ol class="lp-remove-list">' + c.log.slice().reverse().map(l => '<li>' + escapeHtml(l) + '</li>').join('') + '</ol>' : '<div class="muted">Nothing yet.</div>') + '</div>';
}
// Hair styles follow the sex, as character creation allows: A-E for a male, A-G for a female (FPC-748).
function lpCustomHairRange(){
  const sex = document.getElementById("cb_sex"), hair = document.getElementById("cb_hairStyle");
  if (!sex || !hair) return;
  const max = sex.value === "f" ? 6 : 4;
  [...hair.options].forEach(o => { const off = Number(o.value) > max; o.hidden = off; o.disabled = off; });
  if (Number(hair.value) > max) hair.value = String(max);
}
function lpCustomEdit(d){
  lpState.cbEdit = d ? d.name : null;
  const $ = id => document.getElementById(id);
  $("cb_title").textContent = d ? "Edit " + d.name : "New custom bot";
  $("cb_add").textContent = d ? "Save changes" : "+ Add custom bot";
  $("cb_cancel").style.display = d ? "" : "none";
  $("cb_name").value = d ? d.name : "";
  $("cb_class").value = d ? String(d.classId) : "88";
  $("cb_sex").value = d ? d.sex : "m";
  $("cb_face").value = d ? String(d.face) : "0";
  lpCustomHairRange();
  $("cb_hairStyle").value = d ? String(d.hairStyle) : "0";
  $("cb_hairColor").value = d ? String(d.hairColor) : "0";
  $("cb_greed").value = d ? String(d.greed) : "50";
  if (d) lpCustomTownOption($("cb_town"), d.town);
  $("cb_town").value = d ? d.town : "";
  $("cb_level").value = d ? String(d.startLevel) : "1";
  $("cb_class").disabled = $("cb_sex").disabled = !!(d && d.born); // locked once the bot is born
  if (d) $("cb_form").scrollIntoView({ block: "start" });
}
async function lpCustomSend(op, message){
  if (!(await lpWriteRequest([], null, false, [op]))) return false;
  toast(message + " The server applies it on its next tick (or its next start); see the log on this page.");
  return true;
}
async function lpCustomSave(){
  const $ = id => document.getElementById(id);
  const name = $("cb_name").value.trim();
  if (!/^[A-Za-z0-9]{1,16}$/.test(name)){ alert('Bot name must be 1-16 letters/digits.'); return; }
  const others = lpCustom().designs.filter(d => d.name.toLowerCase() !== String(lpState.cbEdit || "").toLowerCase());
  if (others.some(d => d.name.toLowerCase() === name.toLowerCase())){ alert('A custom bot with that name is already in the list.'); return; }
  const level = parseInt($("cb_level").value, 10), greed = parseInt($("cb_greed").value, 10);
  if (!(level >= 1 && level <= 80)){ alert('Starting level must be 1-80.'); return; }
  if (!(greed >= 0 && greed <= 100)){ alert('Playstyle must be 0-100.'); return; }
  const design = { name, race: lpCustomRaceOf($("cb_class").value), class: Number($("cb_class").value), sex: $("cb_sex").value,
    face: Number($("cb_face").value), hair: Number($("cb_hairStyle").value), color: Number($("cb_hairColor").value), greed, town: $("cb_town").value, level };
  const editing = lpState.cbEdit;
  if (await lpCustomSend({ op: "save", name: editing || null, design }, editing ? "Changes to " + editing + " sent." : name + " sent (saved switched off).")) lpCustomEdit(null);
}
function lpCustomAct(act, name){
  const d = lpCustom().designs.find(x => x.name === name && !x.deleted);
  if (!d) return;
  if (act === "edit"){ lpCustomEdit(d); return; }
  if (act === "delete"){
    psModal("Delete " + name + "?", '<p>The design is deleted' + (d.botId ? ', and its bot, its character and everything it owns are deleted for good' : '') + '.</p>', null,
      () => { lpCustomSend({ op: "delete", name }, name + ": delete sent."); }, "Delete");
    return;
  }
  if (act === "off" && d.botId){
    psModal("Switch " + name + " off?", '<p>Its bot, its character and everything it owns are deleted. The design is kept: switched on again, it is born anew at its starting level.</p>', null,
      () => { lpCustomSend({ op: "off", name }, name + ": switch off sent."); }, "Switch off");
    return;
  }
  lpCustomSend({ op: act, name }, name + ": switch " + act + " sent.");
}
// Custom bots: import and export (FPC-749).
// A file of hand-made designs, JSON (a list, or {"bots": [...]}) or text (one bot a line in the GM command's key=value form).
// The page checks each row by the form's rules first, then sends the good rows in one request: the server applies them in
// order by its own rules and writes one log line per bot. A name that is already a design edits that design.
const LP_CB_IMPORT_MAX = 200; // CustomBots.LOG_SIZE holds one answer for each
const LP_CB_FIELDS = ["name", "class", "sex", "face", "hair", "color", "greed", "town", "level", "on"];
const LP_CB_ALIAS = { hairstyle: "hair", haircolor: "color", startlevel: "level", classid: "class", hometown: "town", enabled: "on" };
const LP_CB_EXAMPLE = [
  { name: "Halvard", class: "Phoenix Knight", sex: "m", face: 1, hair: 3, color: 2, greed: 40, town: "", level: 20 },
  { name: "Selene", class: "Mystic Muse", sex: "f", face: 0, hair: 6, color: 1, greed: 60, level: 1 },
  { name: "Grumbar", class: "Maestro", sex: "m", level: 40, on: true }
];
function lpCbClassId(v){
  if (v == null || v === "") return -1;
  if (/^\d{1,3}$/.test(String(v).trim())) return LP_CLASS_NAMES[Number(v)] ? Number(v) : -1;
  const plain = String(v).replace(/[\s_]/g, "").toLowerCase();
  const hit = Object.keys(LP_CLASS_NAMES).find(id => LP_CLASS_NAMES[id].replace(/\s/g, "").toLowerCase() === plain);
  return hit == null ? -1 : Number(hit);
}
// @return the rows of a file as plain objects with lower-case keys, or throws with a plain message
function lpCbParse(text){
  const t = String(text || "").replace(/^\uFEFF/, "").trim();
  if (!t) throw new Error("The file is empty.");
  let rows;
  if (t[0] === "[" || t[0] === "{"){
    let json;
    try { json = JSON.parse(t); } catch (e){ throw new Error("The file is not valid JSON: " + e.message); }
    rows = Array.isArray(json) ? json : (json && Array.isArray(json.bots) ? json.bots : null);
    if (!rows) throw new Error('A JSON file must hold a list of bots, or {"bots": [ ... ]}.');
  } else {
    rows = t.split(/\r?\n/).map(l => l.trim()).filter(l => l && l[0] !== "#").map(l => {
      const o = {};
      l.split(/\s+/).forEach(w => { const i = w.indexOf("="); if (i > 0) o[w.slice(0, i)] = w.slice(i + 1); else o["?" + w] = w; });
      return o;
    });
  }
  return rows.map(r => {
    const o = {};
    if (r && typeof r === "object") Object.keys(r).forEach(k => { const key = k.toLowerCase(); o[LP_CB_ALIAS[key] || key] = r[k]; });
    return o;
  });
}
// @return {name, design, on, existing, errors} for one row; names seen earlier in the file are refused
function lpCbCheck(row, seen, designs, towns){
  const errors = [];
  Object.keys(row).forEach(k => { if (LP_CB_FIELDS.indexOf(k) < 0) errors.push(k[0] === "?" ? '"' + k.slice(1) + '" is not key=value' : 'unknown field "' + k + '"'); });
  const name = String(row.name == null ? "" : row.name).trim();
  if (!/^[A-Za-z0-9]{1,16}$/.test(name)) errors.push("name must be 1-16 letters/digits");
  else if (seen.has(name.toLowerCase())) errors.push("name is twice in the file");
  seen.add(name.toLowerCase());
  const existing = designs.find(d => !d.deleted && d.name.toLowerCase() === name.toLowerCase()) || null;
  const num = (k, lo, hi, def) => {
    if (row[k] == null || row[k] === "") return def;
    const n = Number(row[k]);
    if (!Number.isInteger(n) || n < lo || n > hi){ errors.push(k + " must be " + lo + "-" + hi); return def; }
    return n;
  };
  let cls = existing ? existing.classId : -1;
  if (row.class != null && row.class !== ""){
    cls = lpCbClassId(row.class);
    if (cls < 0) errors.push('unknown class "' + row.class + '"');
    else if (cls < 88) errors.push(lpClassName(cls) + " is not a third class (give the path's final class, e.g. Duelist)");
  } else if (!existing) errors.push("class is missing");
  let sex = existing ? existing.sex : "m";
  if (row.sex != null && row.sex !== ""){
    const s = String(row.sex).toLowerCase();
    if (["m", "f", "male", "female"].indexOf(s) < 0) errors.push("sex must be m or f"); else sex = s[0];
  }
  const face = num("face", 0, 2, existing ? existing.face : 0);
  const hair = num("hair", 0, sex === "f" ? 6 : 4, existing ? existing.hairStyle : 0);
  const color = num("color", 0, 3, existing ? existing.hairColor : 0);
  const greed = num("greed", 0, 100, existing ? existing.greed : 50);
  const level = num("level", 1, 80, existing ? existing.startLevel : 1);
  let town = existing ? existing.town : "";
  if (row.town != null){
    const want = String(row.town).trim();
    if (!want || /^starting[ _]village$/i.test(want)) town = "";
    else {
      const plain = x => x.replace(/[\s_]/g, "").toLowerCase();
      const hit = (towns || []).find(x => plain(x) === plain(want));
      if (towns && towns.length && !hit) errors.push('unknown town "' + want + '"'); else town = hit || want;
    }
  }
  if (existing && existing.born && ((cls >= 0 && cls !== existing.classId) || sex !== existing.sex)) errors.push("class and sex lock once the bot is born");
  const on = row.on == null || row.on === "" ? null : (row.on === true || /^(true|yes|1|on)$/i.test(String(row.on)));
  const design = { name, race: lpCustomRaceOf(cls), class: cls, sex, face, hair, color, greed, town, level };
  return { name, design, on, existing, errors };
}
function lpCbChecked(){
  const imp = lpState.cbImport;
  if (!imp || !imp.rows) return [];
  const seen = new Set(), c = lpCustom();
  return imp.rows.map(r => lpCbCheck(r, seen, c.designs, c.towns));
}
function lpCbDownload(fileName, text){
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([text], { type: "application/json" }));
  a.download = fileName;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}
function lpCbExport(){
  const list = lpCustom().designs.filter(d => !d.deleted).map(d => {
    const o = { name: d.name, class: lpClassName(d.classId), sex: d.sex, face: d.face, hair: d.hairStyle, color: d.hairColor, greed: d.greed };
    if (d.town) o.town = d.town;
    o.level = d.startLevel; o.on = !!d.enabled;
    return o;
  });
  if (!list.length){ toast("There are no designs to export yet."); return; }
  lpCbDownload("custom-bots.json", "[\n" + list.map(o => "  " + JSON.stringify(o)).join(",\n") + "\n]\n");
}
function lpCbPick(){
  const input = document.createElement("input");
  input.type = "file"; input.accept = ".json,.txt,application/json,text/plain";
  input.addEventListener("change", async () => {
    const f = input.files && input.files[0];
    if (!f) return;
    let rows;
    try { rows = lpCbParse(await f.text()); } catch (e){ alert(e.message); return; }
    if (!rows.length){ alert("The file holds no bots."); return; }
    if (rows.length > LP_CB_IMPORT_MAX){ alert("The file holds " + rows.length + " bots; import at most " + LP_CB_IMPORT_MAX + " at a time (split the file)."); return; }
    lpState.cbImport = { file: f.name, rows, on: lpState.cbImport ? lpState.cbImport.on : false };
    lpRenderView();
  });
  input.click();
}
async function lpCbSend(){
  const imp = lpState.cbImport;
  if (!imp) return;
  const good = lpCbChecked().filter(r => !r.errors.length);
  if (!good.length) return;
  const ops = [];
  good.forEach(r => {
    ops.push({ op: "save", name: r.existing ? r.existing.name : null, design: r.design });
    const on = r.on == null ? imp.on : r.on;
    if (on && !(r.existing && r.existing.enabled)) ops.push({ op: "on", name: r.name });
  });
  if (!(await lpWriteRequest([], null, false, ops))) return;
  lpState.cbImport = null;
  lpRenderView();
  toast(good.length + " bot(s) sent. The server applies them on its next tick (or its next start); the log on this page shows each one.");
}
function lpCbGuideHtml(){
  return '<div class="muted cb-guide">' +
    '<p>A file is a JSON list of bots, one object each, or a text file with one bot a line in the form <code>name=Halvard class=Phoenix_Knight sex=m hair=3 level=20</code> (lines starting with # are skipped). ' +
    'At most ' + LP_CB_IMPORT_MAX + ' bots a file. A name that is already a design changes that design; a field left out keeps its value (or the default for a new bot).</p>' +
    '<table class="lp-table"><tr><th>Field</th><th>Allowed</th><th>Default</th></tr>' +
    '<tr><td>name</td><td>1-16 letters or digits, not taken by another character</td><td>required</td></tr>' +
    '<tr><td>class</td><td>the path\'s third class, by name or id: ' + escapeHtml(lpCustomFinals(Object.keys(LP_CLASS_NAMES).map(Number)).map(lpClassName).join(", ")) + '. The race follows from it.</td><td>required</td></tr>' +
    '<tr><td>sex</td><td>m or f</td><td>m</td></tr>' +
    '<tr><td>face</td><td>0-2</td><td>0</td></tr>' +
    '<tr><td>hair</td><td>0-4 male, 0-6 female</td><td>0</td></tr>' +
    '<tr><td>color</td><td>0-3</td><td>0</td></tr>' +
    '<tr><td>greed</td><td>0-100 (0 experience only, 100 adena most)</td><td>50</td></tr>' +
    '<tr><td>town</td><td>' + escapeHtml((lpCustom().towns || []).join(", ") || "a home town from the form\'s list") + ', or empty for its race\'s starting village</td><td>starting village</td></tr>' +
    '<tr><td>level</td><td>1-80, starting level at birth</td><td>1</td></tr>' +
    '<tr><td>on</td><td>true or false: switch it on after saving</td><td>the import\'s tick box</td></tr>' +
    '</table></div>';
}
function lpCbPreviewHtml(){
  const imp = lpState.cbImport;
  if (!imp) return "";
  const rows = lpCbChecked(), good = rows.filter(r => !r.errors.length).length;
  const body = rows.map((r, i) => '<tr' + (r.errors.length ? ' class="cb-bad"' : '') + '><td class="n">' + (i + 1) + '</td><td><b>' + escapeHtml(r.name || "?") + '</b></td>' +
    '<td>' + (r.design.class >= 0 ? escapeHtml(r.design.race + " " + (r.design.sex === "f" ? "female" : "male") + ", " + lpClassName(r.design.class)) : "") + '</td>' +
    '<td class="n">' + r.design.level + '</td>' +
    '<td>' + (r.errors.length ? escapeHtml(r.errors.join("; ")) : (r.existing ? "changes the design" : "new")) + '</td></tr>').join('');
  return '<div class="cb-import"><div class="muted">' + escapeHtml(imp.file) + ': ' + rows.length + ' bot(s), ' + good + ' ready' + (good < rows.length ? ', ' + (rows.length - good) + ' with problems (skipped)' : '') + '.</div>' +
    '<table class="lp-table"><tr><th>#</th><th>Name</th><th>Race and class path</th><th>Start level</th><th>Check</th></tr>' + body + '</table>' +
    '<div class="row" style="margin-top:8px;align-items:center"><label class="cb-on"><input type="checkbox" id="cb_imp_on"' + (imp.on ? ' checked' : '') + ' /> switch them on</label>' +
    '<button type="button" id="cb_imp_go" class="btn btn-ghost lp-btn"' + (good ? '' : ' disabled') + '>Create ' + good + ' bot(s)</button>' +
    '<button type="button" id="cb_imp_cancel" class="btn btn-ghost lp-btn">Cancel</button></div></div>';
}
