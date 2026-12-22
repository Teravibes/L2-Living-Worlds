/* ============================================================
 * Navigation: grouped sidebar, overview, search, review
 * ------------------------------------------------------------
 * The sidebar replaces the old row of tabs. Every entry is still a ".tab" button with a data-tab id and every
 * page a ".panel" section, so switchTab and the data tabs (playstyles, clans, population map, monitor) work
 * exactly as before; only the chrome around them changed.
 * ============================================================ */
const NAV_ICONS = {
  home:'<path d="M4 11l8-7 8 7v9h-5v-6H9v6H4z"/>',
  xp:'<path d="M4 18l5-6 4 3 7-9"/><path d="M15 6h5v5"/>',
  drop:'<path d="M12 3l3 6 6 1-4.5 4 1 6.5L12 17l-5.5 3.5 1-6.5L3 10l6-1z"/>',
  quest:'<path d="M6 3h9l3 3v15H6z"/><path d="M9 9h6M9 13h6M9 17h4"/>',
  raid:'<path d="M4 20l6-6M14 4l6 6-8 8-6-6z"/>',
  fall:'<path d="M12 3v13M7 11l5 5 5-5"/><path d="M5 21h14"/>',
  phantom:'<circle cx="12" cy="8" r="4"/><path d="M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6"/>',
  pvp:'<path d="M5 19L19 5M15 5h4v4M5 5l5 5M14 14l5 5M19 15v4h-4"/>',
  olymp:'<circle cx="12" cy="9" r="5"/><path d="M9 13.5L7 21l5-3 5 3-2-7.5"/>',
  style:'<path d="M4 6h10M4 12h16M4 18h7"/><circle cx="17" cy="6" r="2"/><circle cx="14" cy="18" r="2"/>',
  clan:'<path d="M6 3h12v8c0 5-6 10-6 10S6 16 6 11z"/>',
  map:'<path d="M3 6l6-2 6 2 6-2v14l-6 2-6-2-6 2z"/><path d="M9 4v14M15 6v14"/>',
  live:'<circle cx="12" cy="12" r="3"/><path d="M5.5 5.5a9 9 0 0 0 0 13M18.5 5.5a9 9 0 0 1 0 13"/>',
  clock:'<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  raw:'<path d="M8 6l-5 6 5 6M16 6l5 6-5 6"/>',
  coin:'<ellipse cx="12" cy="7" rx="7" ry="3"/><path d="M5 7v5c0 1.7 3.1 3 7 3s7-1.3 7-3V7M5 12v5c0 1.7 3.1 3 7 3s7-1.3 7-3v-5"/>',
  gear:'<circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"/>',
  chev:'<path d="M6 9l6 6 6-6"/>'
};
function navIcon(n){
  return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + (NAV_ICONS[n] || "") + '</svg>';
}
const navUi = { open: new Set(), shown: new Set() };   // expanded rows, collapsed groups the user opened

// Sidebar entries, in order. A settings page only appears when its file was found in the picked folder.
function navItems(){
  const cfg = id => { const p = PANELS.find(q => q.id === id); return p && state.files[p.file] ? { id, nav:p.nav || p.title, icon:p.icon } : null; };
  return [
    { group:null, items:[{ id:"__ov", nav:"Overview", icon:"home", open:() => ovRender() }] },
    { group:"Rates", items:[cfg("xp"), cfg("drops"), cfg("quest")] },
    { group:"Phantoms", items:[cfg("phantoms"), cfg("pvp"), cfg("olympiad"),
      { id:"__ps", nav:"Playstyles", icon:"style", open:() => psRender() },
      { id:"__bc", nav:"Bot Clans", icon:"clan", open:() => bcRender() }] },
    { group:"World", items:[cfg("raids"), cfg("gameplay"), cfg("combatlimits"), cfg("communityboard"),
      { id:"__fpc", nav:"Population map", icon:"map", open:() => fpcOpenTab() }] },
    { group:"Living Population", items:[
      { id:"__lp_ov", nav:"Overview", icon:"live", open:() => lpOpen("__lp_ov") },
      { id:"__lp", nav:"World map", icon:"map", open:() => lpOpen("__lp") },
      { id:"__lp_bots", nav:"Bots", icon:"phantom", open:() => lpOpen("__lp_bots") },
      { id:"__lp_rank", nav:"Rankings", icon:"olymp", open:() => lpOpen("__lp_rank") },
      { id:"__lp_clans", nav:"Clans", icon:"clan", open:() => lpOpen("__lp_clans") },
      { id:"__lp_custom", nav:"Custom bots", icon:"phantom", open:() => lpOpen("__lp_custom") },
      { id:"__lp_market", nav:"Market", icon:"coin", open:() => lpOpen("__lp_market") },
      { id:"__lp_hist", nav:"History", icon:"clock", open:() => lpOpen("__lp_hist") },
      { id:"livingpop", nav:"Settings", icon:"gear" }] },
    { group:"Advanced", items:[{ id:"__raw", nav:"Raw editor", icon:"raw", open:() => rawRefresh() }] },
  ].map(g => ({ group:g.group, items:g.items.filter(Boolean) })).filter(g => g.items.length);
}
function navFind(id){
  for (const g of navItems()) for (const it of g.items) if (it.id === id) return it;
  return null;
}
function openTab(id){
  if (!document.querySelector('.panel[data-panel="' + id + '"]')) id = "__ov";
  switchTab(id);
  const it = navFind(id);
  if (it && it.open) it.open();
}
function navFooter(){
  const f = document.createElement("div");
  f.className = "side-foot";
  f.innerHTML =
    '<label class="keys-toggle">Show ini key names <span class="toggle sm"><input type="checkbox" id="keysToggle"><span class="track"></span><span class="thumb"></span></span></label>' +
    '<button type="button" class="btn btn-ghost" id="setupGuide">Setup guide</button>' +
    '<button type="button" class="btn btn-ghost" id="resetAll">Reset all settings to defaults</button>' +
    '<p>Changes apply in game with <code class="inl">//reload config</code>. Settings on pages marked restart need a server restart.</p>' +
    '<a class="old-link" href="index_old.html" title="The previous layout, with the same files and settings">Open the old editor</a>';
  f.querySelector("#resetAll").onclick = resetAll;
  f.querySelector("#setupGuide").onclick = wzOpen;
  const cb = f.querySelector("input");
  cb.checked = document.body.classList.contains("show-keys");
  cb.onchange = () => {
    document.body.classList.toggle("show-keys", cb.checked);
    try{ localStorage.setItem("l2admin-keys", cb.checked ? "1" : ""); }catch(_){}
  };
  return f;
}
// Settings page shown when the picked folder has no Living Population module, so the switch still leads somewhere.
function lpMissingPanel(){
  const sec = document.createElement("section");
  sec.className = "panel curated";
  sec.dataset.panel = "livingpop";
  sec.innerHTML =
    '<div class="panel-head"><p class="eyebrow">Living Population</p><h2>Settings</h2>' +
    '<p>Living Population module not installed.</p>' +
    '<span class="file-chip">game/modules/living-population/config/module.ini</span></div>' +
    '<div class="note">This server folder has no Living Population module, so there are no settings to show. ' +
    'Copy the living-population folder into game/modules, then pick the folder again.</div>';
  return sec;
}
/* ---------- settings rows ---------- */
// The value the file had when it was loaded or last saved, so a row can show it was changed.
function savedVal(file, key){
  const sub = subKey(key);
  if (sub) return listEntry(savedVal(file, sub.list), sub.id);
  const f = state.files[file];
  if (!f) return null;
  if (!f._orig || f._origText !== f.original){ f._orig = parseIni(f.original); f._origText = f.original; }
  const i = f._orig.keyIndex[key];
  return i == null ? null : f._orig.lines[i].value.trim();
}
function isModified(file, key){
  const now = getVal(file, key);
  return now !== null && now !== savedVal(file, key);
}
function panelDirty(p){ return p.fields.some(fd => fd.key && isModified(p.file, fd.key)); }
/* ---------- reset to defaults (a row, a page, a file, everything) ---------- */
function sameVal(cur, def){
  const a = (cur == null) ? null : String(cur), b = String(def);
  return a !== null && (isBoolVal(a) && isBoolVal(b) ? a.toLowerCase() === b.toLowerCase() : a === b);
}
// The [key, default] pairs of a file's keys that differ from the shipped default. A key the shipped file does not have
// is left alone (an old or custom key has no known default, and blank is not the server's default); a file the project
// does not ship is left alone too.
function fileResets(name){
  const d = INI_DEFAULTS[name], f = state.files[name];
  if (!d || !f) return [];
  return Object.keys(f.keyIndex).filter(k => Object.prototype.hasOwnProperty.call(d, k)).map(k => [k, d[k]]).filter(([k, def]) => !sameVal(getVal(name, k), def));
}
function applyResets(name, list){ list.forEach(([key, def]) => setVal(name, key, def)); }
function resetPage(p){
  const list = p.fields.filter(fd => fd.key && fd.default != null && !sameVal(getVal(p.file, fd.key), fd.default)).map(fd => [fd.key, fd.default]);
  if (!list.length){ toast("This page is already at its defaults."); return; }
  if (!confirm("Reset " + list.length + " setting" + (list.length === 1 ? "" : "s") + " on this page to the defaults?\n\nNothing is saved until you press Save.")) return;
  applyResets(p.file, list);
  syncControls();
  toast("Reset " + list.length + " to defaults. Review and Save to keep it.");
}
function resetRaw(name, body){
  const list = fileResets(name);
  if (!list.length){ toast("This file is already at its defaults."); return; }
  if (!confirm("Reset " + list.length + " setting" + (list.length === 1 ? "" : "s") + " in " + state.files[name].relPath + " to the defaults?\n\nNothing is saved until you press Save.")) return;
  applyResets(name, list);
  renderRawFile(name, body);
  syncControls();
  toast("Reset " + list.length + " to defaults. Review and Save to keep it.");
}
function resetAll(){
  const jobs = Object.keys(state.files).map(name => [name, fileResets(name)]).filter(j => j[1].length);
  const n = jobs.reduce((sum, j) => sum + j[1].length, 0);
  if (!n){ toast("Everything is already at its defaults."); return; }
  if (!confirm("Reset " + n + " setting" + (n === 1 ? "" : "s") + " in " + jobs.length + " file" + (jobs.length === 1 ? "" : "s") + " to the defaults?\n\nThis covers every page, Rates included. Nothing is saved until you press Save, and Review can undo each change.")) return;
  jobs.forEach(([name, list]) => applyResets(name, list));
  buildTabs();
  toast("Reset " + n + " to defaults. Review and Save to keep it.");
}
function fieldDefault(key){
  for (const p of PANELS) for (const fd of p.fields) if (fd.key === key) return fd.default;
  return null;
}

function buildGroup(p, fd){
  const id = p.id + ":" + (fd.heading || "");
  const el = document.createElement("section");
  el.className = "group" + (fd.collapsed && !navUi.shown.has(id) ? " collapsed" : "");
  el.innerHTML = '<div class="group-h">' + (fd.heading ? '<h3>' + escapeHtml(fd.heading) + '</h3>' : '') +
    '<span class="cnt"></span>' +
    (fd.heading ? '<button type="button" class="group-tg">' + navIcon("chev") + '<span></span></button>' : '') + '</div><div class="list"></div>';
  const tg = el.querySelector(".group-tg");
  const label = () => {
    const c = el.classList.contains("collapsed");
    if (tg){ tg.querySelector("span").textContent = c ? "Show" : "Hide"; tg.setAttribute("aria-expanded", String(!c)); }
    el.querySelector(".cnt").textContent = c ? el.querySelectorAll(".row").length + " settings" : "";
  };
  if (tg) tg.onclick = () => {
    el.classList.toggle("collapsed");
    if (el.classList.contains("collapsed")) navUi.shown.delete(id); else navUi.shown.add(id);
    label();
  };
  el._label = label;
  return { el, list: el.querySelector(".list") };
}

function buildRow(p, fd){
  const cur = getVal(p.file, fd.key);
  const f = state.files[p.file];
  const row = document.createElement("div");
  row.className = "row" + (fd.parent ? " child" : "") + (navUi.open.has(fd.key) ? " open" : "");
  row.dataset.key = fd.key; row.dataset.file = p.file;
  const hasDef = fd.default != null;
  row.innerHTML =
    '<div class="row-main"><div class="row-text">' +
      '<div class="row-label">' + escapeHtml(fd.label) +
        '<span class="mod-dot" title="Changed, not saved yet"></span></div>' +
      (fd.short ? '<div class="row-short">' + escapeHtml(fd.short) + '</div>' : '') +
      '<div class="row-key">' + escapeHtml(fd.key) + '</div>' +
    '</div><div class="control"></div>' +
    '<button type="button" class="more" aria-expanded="' + navUi.open.has(fd.key) + '" aria-label="More about ' + escapeHtml(fd.label) + '">' + navIcon("chev") + '</button></div>' +
    '<div class="row-detail"><p>' + escapeHtml(fd.help || "") + '</p><div class="row-meta">' +
      '<span>Key <code>' + escapeHtml(fd.key) + '</code></span>' +
      '<span>File <code>' + escapeHtml(f ? f.relPath : p.file) + '</code></span>' +
      (hasDef ? '<span>Default <code>' + escapeHtml(fd.default) + '</code></span><button type="button" class="reset">Reset to default</button>' : '') +
    '</div></div>';
  row.querySelector(".control").appendChild(makeControl(p.file, fd, cur));
  const more = row.querySelector(".more");
  more.onclick = () => {
    const open = row.classList.toggle("open");
    more.setAttribute("aria-expanded", String(open));
    if (open) navUi.open.add(fd.key); else navUi.open.delete(fd.key);
  };
  const reset = row.querySelector(".reset");
  if (reset) reset.onclick = () => { setVal(p.file, fd.key, fd.default); syncControls(); };
  return row;
}

function buildMaster(p, fd){
  const box = document.createElement("div");
  box.className = "master row";
  box.dataset.key = fd.key; box.dataset.file = p.file; box.dataset.master = "1";
  box.innerHTML = '<div class="t"><b>' + escapeHtml(fd.label) + ' <span class="state-pill"></span><span class="mod-dot" title="Changed, not saved yet"></span></b>' +
    '<span>' + escapeHtml(fd.short || "") + '</span><div class="row-key">' + escapeHtml(fd.key) + '</div></div><div class="control"></div>';
  box.querySelector(".control").appendChild(makeControl(p.file, fd, getVal(p.file, fd.key)));
  return box;
}

// Dependent rows grey out while their parent switch is off; a page master switch dims the whole page.
function refreshCuratedState(){
  document.querySelectorAll(".panel.curated").forEach(sec => {
    const p = PANELS.find(q => q.id === sec.dataset.panel);
    if (!p) return;
    const on = key => /^true$/i.test(getVal(p.file, key) ?? fieldDefault(key) ?? "false");
    sec.querySelectorAll(".row[data-key]").forEach(row => {
      const fd = p.fields.find(x => x.key === row.dataset.key);
      if (!fd) return;
      row.classList.toggle("modified", isModified(p.file, fd.key));
      const parent = fd.parent && p.fields.find(x => x.key === fd.parent);
      row.classList.toggle("disabled", !!(parent && parent.type === "bool" && !on(parent.key)));
      if (fd.master){
        const pill = row.querySelector(".state-pill");
        const isOn = on(fd.key);
        pill.textContent = isOn ? "On" : "Off";
        pill.classList.toggle("on", isOn);
        const groups = sec.querySelector(".groups");
        if (groups) groups.classList.toggle("off", !isOn);
        const msg = sec.querySelector(".off-msg");
        if (msg) msg.classList.toggle("hidden", isOn);
      }
    });
    sec.querySelectorAll(".group").forEach(g => g._label && g._label());
  });
}

// Put the current values back into the controls after a reset or an undo.
function syncControls(){
  document.querySelectorAll(".panel.curated .row[data-key]").forEach(row => {
    const v = getVal(row.dataset.file, row.dataset.key);
    const inp = row.querySelector(".control input, .control select");
    if (!inp || v === null || inp === document.activeElement) return;
    if (inp.type === "checkbox") inp.checked = /^true$/i.test(v); else inp.value = v;
  });
  refreshCuratedState();
}

/* ---------- overview ---------- */
function ovBuildPanel(){
  const sec = document.createElement("section");
  sec.className = "panel"; sec.dataset.panel = "__ov";
  sec.innerHTML = '<div class="panel-head"><h2>Overview</h2><p>Your server at a glance. Pick a card to change it, or press Ctrl K to find any setting by name.</p></div><div id="ovBody"></div>';
  return sec;
}
function ovRender(){
  const body = document.getElementById("ovBody");
  if (!body) return;
  const v = (file, key) => { const x = getVal(file, key); return x == null ? (fieldDefault(key) ?? "-") : x; };
  const onOff = (file, key) => /^true$/i.test(v(file, key)) ? "On" : "Off";
  const cards = [];
  const card = (id, icon, title, facts) => cards.push('<button type="button" class="ov-card" data-go="' + id + '"><div class="ov-h">' + navIcon(icon) + '<b>' + escapeHtml(title) + '</b></div>' +
    facts.map(f => '<div class="ov-fact"><span>' + escapeHtml(f[0]) + '</span><strong>' + escapeHtml(f[1]) + '</strong></div>').join("") + '</button>');
  const R = "Rates.ini", F = "FakePlayers.ini", O = "PhantomOlympiad.ini", N = "NPC.ini";
  if (state.files[R]) card("xp", "xp", "Rates", [["XP and SP", v(R,"RateXp") + "x / " + v(R,"RateSp") + "x"],
    ["Drops", v(R,"DeathDropAmountMultiplier") + "x amount, " + v(R,"DeathDropChanceMultiplier") + "x chance"],
    ["Adena drops", v(R,"DropAmountMultiplierByItemId:57") + "x amount, " + v(R,"DropChanceMultiplierByItemId:57") + "x chance"],
    ["Quest rewards", v(R,"RateQuestRewardXP") + "x XP, " + v(R,"RateQuestRewardAdena") + "x adena"]]);
  if (state.files[F]){
    card("phantoms", "phantom", "Phantoms", [["Share party XP", onOff(F,"FakePlayerPartyExpShare")], ["Share loot", onOff(F,"FakePlayerPartyLootShare")],
      ["Enchanted gear", v(F,"FakePlayerRecruitEnchantChance") + "%, +" + v(F,"FakePlayerRecruitEnchantMin") + " to +" + v(F,"FakePlayerRecruitEnchantMax")]]);
    card("pvp", "pvp", "Phantom PvP", [["Status", onOff(F,"PhantomPvpEnabled")], ["Aggressive phantoms", v(F,"PhantomPvpAggressorPercent") + "%"], ["Duels", onOff(F,"PhantomPvpDuels")]]);
  }
  if (state.files[O]) card("olympiad", "olymp", "Phantom Olympiad", [["Status", onOff(O,"PhantomOlympiadEnabled")], ["Roster", v(O,"PhantomOlympiadRosterSize") + " nobles"],
    ["Levels", v(O,"PhantomOlympiadMinLevel") + " to " + v(O,"PhantomOlympiadMaxLevel")]]);
  if (state.files[LP_MODULE_FILE]) card("livingpop", "live", "Living Population", [["Status", onOff(LP_MODULE_FILE,"Enabled")], ["Bots", v(LP_MODULE_FILE,"PopulationSize")],
    ["Max live near you", (parseInt(v(LP_MODULE_FILE,"HandoffMaxHotBots"), 10) > 0) ? v(LP_MODULE_FILE,"HandoffMaxHotBots") : "same as bots"]]);
  if (state.files[N]) card("raids", "raid", "Raid Bosses", [["Attack", v(N,"RaidPAttackMultiplier") + "% / " + v(N,"RaidMAttackMultiplier") + "%"],
    ["Defense", v(N,"RaidPDefenceMultiplier") + "% / " + v(N,"RaidMDefenceMultiplier") + "%"], ["Regen", v(N,"RaidHpRegenMultiplier") + "% / " + v(N,"RaidMpRegenMultiplier") + "%"]]);
  const tools = [["__ps","style","Playstyles","How each class fights"],["__bc","clan","Bot Clans","Clans, alliances, crests"],
    ["__fpc","map","Population map","Where bots spawn and walk"],["__raw","raw","Raw editor","Every key in every file"]];
  body.innerHTML = (cards.length ? '<h3 class="ov-t">Settings</h3><div class="ov-cards">' + cards.join("") + '</div>' : '') +
    '<h3 class="ov-t">Tools</h3><div class="ov-tools">' + tools.map(t => '<button type="button" class="ov-tool" data-go="' + t[0] + '">' + navIcon(t[1]) +
    '<b>' + t[2] + '</b><span>' + t[3] + '</span></button>').join("") + '</div>';
}

/* ---------- raw editor: show current values when it is opened ---------- */
function rawRefresh(){
  const sel = document.querySelector('.panel[data-panel="__raw"] select');
  if (sel && sel.onchange) sel.onchange();
}
function goRaw(file, key){
  openTab("__raw");
  const sel = document.querySelector('.panel[data-panel="__raw"] select');
  if (sel && state.files[file]){ sel.value = file; sel.onchange(); }
  if (!key) return;
  const row = [...document.querySelectorAll('.panel[data-panel="__raw"] .rk')].find(r => { const k = r.querySelector(".rkey"); return k && k.textContent === key; });
  if (row){ row.scrollIntoView({ block:"center" }); flash(row); }
}
function flash(el){ el.classList.remove("flash"); void el.offsetWidth; el.classList.add("flash"); }

// Open a settings page at one row: expand its group if it was folded away and highlight it.
function goSetting(panelId, key){
  openTab(panelId);
  const row = document.querySelector('.panel[data-panel="' + panelId + '"] .row[data-key="' + key + '"]');
  if (!row) return;
  const g = row.closest(".group");
  if (g && g.classList.contains("collapsed")) g.querySelector(".group-tg").click();
  row.scrollIntoView({ block:"center" });
  flash(row);
}

/* ---------- search (Ctrl K) ---------- */
const pal = { sel: 0, items: [] };
function palIndex(){
  const out = [];
  navItems().forEach(g => g.items.forEach(it => out.push({ go:it.id, label:it.nav, sub:g.group || "", where:"Page", hay:it.nav.toLowerCase(), rank:1 })));
  if (state.files[LP_MODULE_FILE]) out.push({ go:"livingpop", label:"Living Population settings", sub:"Living Population", where:"Page", hay:"living population settings", rank:1 });
  const known = new Set();
  PANELS.forEach(p => {
    if (!state.files[p.file]) return;
    p.fields.forEach(fd => {
      if (!fd.key) return;
      known.add(p.file + ":" + fd.key);
      out.push({ go:p.id, key:fd.key, label:fd.label, sub:fd.key, where:p.nav || p.title,
        hay:fd.label.toLowerCase(), hay2:(fd.key + " " + (fd.short || "") + " " + (fd.help || "")).toLowerCase(), rank:0 });
    });
  });
  Object.keys(state.files).forEach(name => {
    const f = state.files[name];
    f.lines.forEach(l => {
      if (l.t !== "kv" || known.has(name + ":" + l.key)) return;
      out.push({ raw:name, key:l.key, label:l.key, sub:f.relPath, where:"Raw editor", hay:l.key.toLowerCase(), rank:2 });
    });
  });
  return out;
}
function palRender(){
  const q = document.getElementById("palInput").value.trim().toLowerCase();
  const all = palIndex();
  let items;
  if (!q) items = all.filter(r => r.rank === 1);
  else {
    const score = r => r.hay.startsWith(q) ? 0 : r.hay.includes(q) ? 1 : (r.hay2 && r.hay2.includes(q)) ? 2 : 9;
    items = all.map(r => ({ r, s:score(r) + (r.rank === 2 ? 0.5 : 0) })).filter(x => x.s < 9).sort((a, b) => a.s - b.s).map(x => x.r);
  }
  pal.items = items.slice(0, 40);
  if (pal.sel >= pal.items.length) pal.sel = 0;
  const box = document.getElementById("palResults");
  box.innerHTML = pal.items.length ? pal.items.map((r, i) => '<button type="button" class="pal-res" data-i="' + i + '" aria-selected="' + (i === pal.sel) + '"><div class="pal-l"><b>' +
    escapeHtml(r.label) + '</b><span>' + escapeHtml(r.sub) + '</span></div><span class="pal-w">' + escapeHtml(r.where) + '</span></button>').join("")
    : '<div class="pal-empty">Nothing matches. Try the ini key name.</div>';
  const cur = box.querySelector('[aria-selected="true"]');
  if (cur) cur.scrollIntoView({ block:"nearest" });
}
function palOpen(){
  if (document.getElementById("editor").classList.contains("hidden")) return;
  document.getElementById("palette").classList.remove("hidden");
  const inp = document.getElementById("palInput");
  inp.value = ""; pal.sel = 0; palRender(); inp.focus();
}
function palClose(){ document.getElementById("palette").classList.add("hidden"); }
function palPick(i){
  const r = pal.items[i];
  if (!r) return;
  palClose();
  if (r.raw) goRaw(r.raw, r.key);
  else if (r.key) goSetting(r.go, r.key);
  else openTab(r.go);
}

/* ---------- review unsaved changes ---------- */
function changedKeys(){
  const out = [];
  Object.keys(state.files).forEach(name => {
    const f = state.files[name];
    if (!f.dirty) return;
    f.lines.forEach(l => {
      if (l.t !== "kv") return;
      const was = savedVal(name, l.key), now = l.value.trim();
      if (was !== now) out.push({ file:name, key:l.key, was, now });
    });
  });
  return out;
}
function changeLabel(c){
  for (const p of PANELS) if (p.file === c.file) for (const fd of p.fields) if (fd.key === c.key) return { label:fd.label, restart:!!p.restart };
  return { label:c.key, restart:false };
}
function undoKey(file, key){
  const f = state.files[file];
  const was = savedVal(file, key);
  if (was === null){
    // The key was appended by this session: drop the line again.
    f.lines = f.lines.filter(l => !(l.t === "kv" && l.key === key));
    f.keyIndex = {};
    f.lines.forEach((l, i) => { if (l.t === "kv") f.keyIndex[l.key] = i; });
    recomputeDirty(file);
  } else {
    setVal(file, key, was);
  }
  syncControls();
  ovRender();
}
function reviewOpen(){
  const list = document.getElementById("reviewList");
  const rows = changedKeys().map(c => {
    const m = changeLabel(c);
    return '<div class="rv-row"><div class="rv-l"><b>' + escapeHtml(m.label) + (m.restart ? ' <span class="tag-restart">Restart</span>' : '') + '</b>' +
      '<span>' + escapeHtml(state.files[c.file].relPath + " · " + c.key) + '</span></div>' +
      '<div class="rv-v">' + (c.was === null ? '<i>new</i>' : '<s>' + escapeHtml(c.was) + '</s>') + ' &rarr; ' + escapeHtml(c.now) + '</div>' +
      '<button type="button" class="btn btn-ghost btn-sm" data-undo-file="' + escapeHtml(c.file) + '" data-undo-key="' + escapeHtml(c.key) + '">Undo</button></div>';
  });
  if (psDirty()) rows.push('<div class="rv-row"><div class="rv-l"><b>Playstyle edits</b><span>' + escapeHtml(PS_FILE) + '</span></div></div>');
  if (bcDirty()) rows.push('<div class="rv-row"><div class="rv-l"><b>Bot Clans edits</b><span>' + escapeHtml(BC_FILE) + ' · restart to apply</span></div></div>');
  if (!rows.length){ reviewClose(); return; }
  list.innerHTML = rows.join("");
  document.getElementById("review").classList.remove("hidden");
}
function reviewClose(){ document.getElementById("review").classList.add("hidden"); }

// One time wiring of the header, palette and review dialog. Called from afterLoad, never at script load,
// so the test harnesses that evaluate this script with a stub document are unaffected.
function wireShell(){
  if (wireShell.done) return;
  wireShell.done = true;
  try{ if (localStorage.getItem("l2admin-keys")) document.body.classList.add("show-keys"); }catch(_){}
  document.getElementById("searchBtn").onclick = palOpen;
  document.getElementById("menuBtn").onclick = () => document.body.classList.toggle("nav-open");
  const inp = document.getElementById("palInput");
  inp.oninput = () => { pal.sel = 0; palRender(); };
  inp.onkeydown = e => {
    if (e.key === "ArrowDown"){ pal.sel = Math.min(pal.sel + 1, pal.items.length - 1); palRender(); e.preventDefault(); }
    else if (e.key === "ArrowUp"){ pal.sel = Math.max(pal.sel - 1, 0); palRender(); e.preventDefault(); }
    else if (e.key === "Enter"){ palPick(pal.sel); e.preventDefault(); }
  };
  document.getElementById("palResults").onclick = e => { const b = e.target.closest(".pal-res"); if (b) palPick(Number(b.dataset.i)); };
  document.getElementById("palette").onclick = e => { if (e.target.id === "palette") palClose(); };
  document.getElementById("reviewBtn").onclick = reviewOpen;
  document.getElementById("reviewClose").onclick = reviewClose;
  document.getElementById("reviewSave").onclick = () => { reviewClose(); saveAll(); };
  document.getElementById("review").onclick = e => {
    if (e.target.id === "review"){ reviewClose(); return; }
    const b = e.target.closest("[data-undo-key]");
    if (b){ undoKey(b.dataset.undoFile, b.dataset.undoKey); reviewOpen(); }
  };
  // Overview cards, tool tiles and the links between the Living Population pages.
  document.getElementById("panels").addEventListener("click", e => {
    const b = e.target.closest("[data-go]");
    if (b) openTab(b.dataset.go);
  });
  window.addEventListener("keydown", e => {
    if ((e.ctrlKey || e.metaKey) && (e.key === "k" || e.key === "K")){ e.preventDefault(); palOpen(); }
    else if (e.key === "Escape"){ palClose(); reviewClose(); document.body.classList.remove("nav-open"); }
  });
  document.addEventListener("click", e => {
    if (document.body.classList.contains("nav-open") && !e.target.closest("#tabs,#menuBtn")) document.body.classList.remove("nav-open");
  }, true);
}

/* ---------- raw editor ---------- */
function buildRawPanel(){
  const sec = document.createElement("section");
  sec.className = "panel"; sec.dataset.panel = "__raw";

  const names = Object.keys(state.files).sort((a,b) => state.files[a].relPath.localeCompare(state.files[b].relPath));
  const bar = document.createElement("div");
  bar.className = "raw-bar";
  bar.innerHTML = '<div class="panel-head" style="margin:0"><h2>Raw editor</h2>' +
    '<p>Every key in any config file. For power users &mdash; no guardrails.</p></div>';
  const sel = document.createElement("select");
  sel.style.marginLeft = "auto";
  names.forEach(n => {
    const o = document.createElement("option"); o.value = n; o.textContent = state.files[n].relPath; sel.appendChild(o);
  });
  sel.onchange = () => renderRawFile(sel.value, body);
  bar.appendChild(sel);
  const rb = document.createElement("button");
  rb.type = "button"; rb.className = "btn btn-ghost"; rb.textContent = "Reset file to defaults";
  rb.onclick = () => resetRaw(sel.value, body);
  bar.appendChild(rb);
  sec.appendChild(bar);

  const body = document.createElement("div");
  body.className = "raw-file";
  sec.appendChild(body);
  if (names.length) renderRawFile(names[0], body);
  return sec;
}

function renderRawFile(basename, body){
  const f = state.files[basename];
  body.innerHTML = "";
  f.lines.forEach((l, idx) => {
    if (l.t !== "kv") return;
    const cmt = commentAbove(f.lines, idx);
    const row = document.createElement("div");
    row.className = "rk";
    const meta = document.createElement("div");
    meta.innerHTML = '<div class="rkey">' + escapeHtml(l.key) + '</div>' +
      (cmt ? '<div class="rcmt">' + escapeHtml(cmt) + '</div>' : '');
    const orig = l.value.trim();
    let control;
    if (isBoolVal(l.value)){
      control = document.createElement("label");
      control.className = "toggle";
      control.style.justifySelf = "start";
      control.innerHTML = '<input type="checkbox"><span class="track"></span><span class="thumb"></span>';
      const cb = control.querySelector("input");
      cb.checked = /^true$/i.test(orig);
      cb.onchange = () => setVal(basename, l.key, cb.checked ? "True" : "False");
    } else {
      control = document.createElement("input");
      control.type = "text";
      control.value = l.value.trim();
      control.oninput = () => { setVal(basename, l.key, control.value); flagChanged(control, control.value, orig); };
    }
    row.appendChild(meta);
    row.appendChild(control);
    body.appendChild(row);
  });
}

function switchTab(id){
  state.activeTab = id;
  const navId = id === "__lp_bot" ? "__lp_bots" : id;   // a bot's own page lives under the Bots entry
  document.querySelectorAll(".tab").forEach(t => t.classList.toggle("active", t.dataset.tab === navId));
  document.querySelectorAll(".panel").forEach(p => p.classList.toggle("active", p.dataset.panel === id));
  document.body.classList.toggle("fpc-active", id === "__fpc");   // full-bleed map tab: suppress the 100vw h-scrollbar
  document.body.classList.toggle("lp-active", id === "__lp" || id === "__lp_hist");     // full-bleed Living Population observer, same reason
  document.body.classList.remove("nav-open");
  window.scrollTo({ top:0 });
}

/* ============================================================
 * Dirty tracking + save
 * ============================================================ */
function dirtyFiles(){ return Object.keys(state.files).filter(n => state.files[n].dirty); }

function refreshDirtyUI(){
  const dirty = dirtyFiles();
  const psd = psDirty();
  const bcd = bcDirty();
  // sidebar dots: a settings page is marked when one of its own rows changed
  document.querySelectorAll(".tab").forEach(t => {
    const id = t.dataset.tab;
    if (id === "__ps"){ t.classList.toggle("dirty", psd); return; }
    if (id === "__bc"){ t.classList.toggle("dirty", bcd); return; }
    if (id === "__raw"){ t.classList.toggle("dirty", dirty.length > 0); return; }
    const panel = PANELS.find(p => p.id === id);
    t.classList.toggle("dirty", !!(panel && state.files[panel.file] && panelDirty(panel)));
  });
  refreshCuratedState();
  // save bar
  const bar = document.getElementById("savebar");
  const msg = document.getElementById("saveMsg");
  const keys = changedKeys();
  const names = [...new Set(keys.map(c => state.files[c.file].relPath))];
  let count = keys.length;
  if (psd){ names.push(PS_FILE); count++; }
  if (bcd){ names.push(BC_FILE); count++; }
  if (count){
    const restart = bcd || keys.some(c => changeLabel(c).restart);
    bar.classList.add("show");
    msg.innerHTML = "<b>" + count + (count === 1 ? " unsaved change" : " unsaved changes") + "</b><span>" +
      names.map(escapeHtml).join(", ") + (restart ? " &middot; needs a restart" : "") + "</span>";
  } else {
    bar.classList.remove("show");
  }
}

// Returns true when everything pending was written (or nothing was pending), false when the save failed.
async function saveAll(){
  const dirty = dirtyFiles();
  const psd = psDirty();
  const bcd = bcDirty();
  if (!dirty.length && !psd && !bcd) return true;
  const btn = document.getElementById("saveBtn");
  btn.disabled = true;
  try{
    if (state.mode === "fs"){
      for (const name of dirty){
        const f = state.files[name];
        const text = serializeIni(f);
        const w = await f.fileHandle.createWritable();
        await w.write(text);
        await w.close();
        f.original = text.replace(/\r\n/g,"\n");
        f.dirty = false;
      }
    } else {
      // download each changed file
      for (const name of dirty){
        const f = state.files[name];
        const text = serializeIni(f);
        downloadText(name, text);
        f.original = text.replace(/\r\n/g,"\n");
        f.dirty = false;
      }
    }
    if (psd) await psSave();
    if (bcd) await bcSave();

    // The halves apply with different commands, so say only what's relevant.
    const parts = [];
    const cfg = dirty.filter(n => n !== LP_MODULE_FILE);
    if (cfg.length) parts.push(cfg.length + " config file" + (cfg.length>1?"s":"") + " (//reload config)");
    if (dirty.includes(LP_MODULE_FILE)) parts.push("the Living Population settings (restart the server to apply)");
    if (psd) parts.push(PS_FILE + " (//phantom playstyle)");
    if (bcd) parts.push(BC_FILE + " (restart to apply)");
    toast((state.mode === "fs" ? "Saved " : "Downloaded ") + parts.join(" and ") +
      (state.mode === "fs" ? "." : " - copy them back over your server files."));
    refreshDirtyUI();
    ovRender();
    return true;
  }catch(err){
    console.error(err);
    toast("Save failed: " + (err && err.message || err), true);
    return false;
  }finally{
    btn.disabled = false;
  }
}

function discardAll(){
  if (!dirtyFiles().length && !psDirty() && !bcDirty()) return;
  if (!confirm("Discard all unsaved changes and reload values from disk?")) return;
  Object.values(state.files).forEach(f => {
    const parsed = parseIni(f.original);
    f.lines = parsed.lines; f.keyIndex = parsed.keyIndex; f.dirty = false;
  });
  if (psState.doc){
    psState.doc = psParse(psState.original);
    psState.sel = 0; psState.openRow = -1;
    psState.learnCache = {};
  }
  if (bcState.doc){
    bcState.doc = bcParse(bcState.original);
  }
  buildTabs();
  refreshDirtyUI();
  toast("Reverted to saved values.");
}

