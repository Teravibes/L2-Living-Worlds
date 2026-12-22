/* ============================================================
 * First time setup wizard
 * ------------------------------------------------------------
 * A short guide over the most important settings for a new player: a preset for the PC, the rates, who fills the
 * world, PvP, and the living world features, then a summary of every setting that will change. Nothing is written
 * until Save on the last page: Save puts the choices into the editor (the same setVal the pages use) and runs the
 * normal saveAll, so the files keep their comments and the save bar, review and discard work as usual.
 *
 * It opens by itself once, the first time the editor opens a game folder that has never run a world (no
 * log/LivingPopulation.json) and has no setup marker. Existing players, whose world already ran, never get it after
 * an update. The marker is config/setup-wizard-done.txt, written on Save, on Skip and on "Not now" with "Don't show
 * this again" ticked; the Setup guide button at the bottom of the sidebar opens the wizard again at any time.
 * ============================================================ */
const WZ_MARKER = "setup-wizard-done.txt";
const WZ_LP = LP_MODULE_FILE;            // living-population/module.ini
const WZ_CLANS = LP_CLANS_FILE;          // living-population/clans.ini

// Every single setting the wizard can change: id -> where it lives and how it is written.
const WZ_FIELDS = {
  PopulationSize:          { file:WZ_LP, key:"PopulationSize", type:"int", label:"Number of living bots" },
  HandoffMaxHotBots:       { file:WZ_LP, key:"HandoffMaxHotBots", type:"int", label:"Live bots near you", show:v => v === 0 ? "No limit" : String(v) },
  ArrivalMode:             { file:WZ_LP, key:"ArrivalMode", type:"enum", label:"How new bots arrive" },
  HandoffAllHot:           { file:WZ_LP, key:"HandoffAllHot", type:"bool", label:"Every bot live" },
  Enabled:                 { file:WZ_LP, key:"Enabled", type:"bool", label:"Living bots" },
  FakePlayerShoutRecruit:  { file:"FakePlayers.ini", key:"FakePlayerShoutRecruit", type:"bool", label:"Party shouts hire phantoms" },
  PhantomOlympiadEnabled:  { file:"PhantomOlympiad.ini", key:"PhantomOlympiadEnabled", type:"bool", label:"Phantom Olympiad nobles" },
  FakePlayerPartyExpShare: { file:"FakePlayers.ini", key:"FakePlayerPartyExpShare", type:"bool", label:"Phantoms take a share of party XP" },
  FakePlayerTownCrowd:     { file:"FakePlayers.ini", key:"FakePlayerTownCrowd", type:"bool", label:"Old town crowd" },
  PhantomFieldHunters:     { file:"FakePlayers.ini", key:"PhantomFieldHunters", type:"bool", label:"Field phantoms" },
  BotPkChancePercent:      { file:WZ_LP, key:"BotPkChancePercent", type:"int", label:"Living player killers", show:v => v + "%" },
  BotPkPlayers:            { file:WZ_LP, key:"BotPkPlayers", type:"bool", label:"Player killers may attack you" },
  PhantomPvpEnabled:       { file:"FakePlayers.ini", key:"PhantomPvpEnabled", type:"bool", label:"Phantom and live bot PvP" },
  PhantomPvpOpenWorldGank: { file:"FakePlayers.ini", key:"PhantomPvpOpenWorldGank", type:"bool", label:"Phantoms start fights" },
  BotDuels:                { file:WZ_LP, key:"BotDuels", type:"bool", label:"Bots duel each other" },
  ClanCount:               { file:WZ_CLANS, key:"ClanCount", type:"int", label:"Living clans", show:v => v === 0 ? "Auto" : String(v) },
  TownTalk:                { file:WZ_LP, key:"TownTalk", type:"bool", label:"Town conversations" },
  BotStalls:               { file:WZ_LP, key:"BotStalls", type:"bool", label:"Bot stalls" },
  BuyOrders:               { file:WZ_LP, key:"BuyOrders", type:"bool", label:"Buy orders" },
  CommunityEnableBuffs:    { file:"CommunityBoard.ini", key:"CommunityEnableBuffs", type:"bool", label:"Board buffer" },
  CommunityEnableMultisells:{ file:"CommunityBoard.ini", key:"CommunityEnableMultisells", type:"bool", label:"Board shops" },
  CommunityEnableTeleports:{ file:"CommunityBoard.ini", key:"CommunityEnableTeleports", type:"bool", label:"Board teleports" },
  EnableAutoPlay:          { file:"AutoPlay.ini", key:"EnableAutoPlay", type:"bool", label:"Auto play" },
};

// The rates page: one pick writes all of these together. The x10 row is the Drops & Spoil page's own example.
const WZ_RATE_KEYS = [
  { key:"RateXp", label:"XP rate", col:"xp" }, { key:"RateSp", label:"SP rate", col:"xp" },
  { key:"DeathDropChanceMultiplier", label:"Drop chance", col:"dc" }, { key:"DeathDropAmountMultiplier", label:"Drop amount", col:"da" },
  { key:"DropAmountMultiplierByItemId:57", label:"Adena amount", col:"ad" },
  { key:"SpoilDropChanceMultiplier", label:"Spoil chance", col:"sc" }, { key:"SpoilDropAmountMultiplier", label:"Spoil amount", col:"sa" },
  { key:"RateQuestRewardXP", label:"Quest XP", col:"q" }, { key:"RateQuestRewardSP", label:"Quest SP", col:"q" },
  { key:"RateQuestRewardAdena", label:"Quest adena", col:"q" }, { key:"QuestItemDropAmountMultiplier", label:"Quest item drops", col:"qi" },
  { key:"BossRateXp", label:"Boss XP rate", col:"boss" }, { key:"BossRateSp", label:"Boss SP rate", col:"boss" },
];
const WZ_RATES = [
  { id:1,  label:"x1",  sub:"Retail",    xp:1,  dc:1, da:1, ad:1,  sc:1, sa:1, q:1,  qi:1, boss:-1 },
  { id:3,  label:"x3",  sub:"Relaxed",   xp:3,  dc:2, da:1, ad:3,  sc:2, sa:1, q:3,  qi:2, boss:-1 },
  { id:5,  label:"x5",  sub:"Mid",       xp:5,  dc:2, da:2, ad:5,  sc:2, sa:2, q:5,  qi:2, boss:-1 },
  { id:10, label:"x10", sub:"Fast",      xp:10, dc:3, da:2, ad:10, sc:3, sa:2, q:10, qi:3, boss:2 },
  { id:25, label:"x25", sub:"Very fast", xp:25, dc:4, da:3, ad:25, sc:4, sa:3, q:25, qi:5, boss:5 },
  { id:50, label:"x50", sub:"Rush",      xp:50, dc:5, da:5, ad:50, sc:5, sa:5, q:50, qi:5, boss:10 },
];

const WZ_PRESETS = [
  { id:"light", name:"Light PC", cost:"light", desc:"A laptop or an older PC, or you want the server to stay quiet in the background.",
    lines:["150 living bots", "Up to 25 live near you", "5 living clans", "Town conversations off"],
    set:{ PopulationSize:150, HandoffMaxHotBots:25, ArrivalMode:"Fixed", HandoffAllHot:false, ClanCount:5, TownTalk:false } },
  { id:"balanced", name:"Balanced", cost:"some", desc:"A normal gaming PC. The world feels busy without loading it much. This is what the server ships with.",
    lines:["500 living bots", "Every bot near you is live", "15 living clans", "Town conversations off"],
    set:{ PopulationSize:500, HandoffMaxHotBots:0, ArrivalMode:"Fixed", HandoffAllHot:false, ClanCount:15, TownTalk:false } },
  { id:"full", name:"Full living world", cost:"heavy", desc:"A strong PC with lots of memory. The biggest, busiest world.",
    lines:["1500 living bots, natural arrivals", "Every bot near you is live", "25 living clans", "Town conversations on"],
    set:{ PopulationSize:1500, HandoffMaxHotBots:0, ArrivalMode:"Natural", HandoffAllHot:false, ClanCount:25, TownTalk:true } },
];
const WZ_COST = { light:["Light","good"], some:["Some CPU","warn"], heavy:["Heavy","bad"] };

const WZ_LAST = 7;
const wz = { open:false, step:0, preset:null, v:{}, start:{}, rate:null, startRate:null, dontShow:false };

/* ---------- reading the files ---------- */
function wzRead(id){
  const f = WZ_FIELDS[id];
  const raw = getVal(f.file, f.key);
  if (raw == null) return null;
  if (f.type === "bool") return /^true$/i.test(raw);
  if (f.type === "enum") return raw;
  const n = Number(raw);
  return isFinite(n) ? n : null;
}
function wzHas(id){ return getVal(WZ_FIELDS[id].file, WZ_FIELDS[id].key) != null; }
// A key missing from Rates.ini (an older or hand-edited file) is no reason to skip the step: it just matches no preset row,
// so the guide offers "Keep my rates" and a preset still writes every key. Only a missing file skips the step.
function wzReadRate(){
  const now = {};
  for (const r of WZ_RATE_KEYS){
    const raw = getVal("Rates.ini", r.key);
    now[r.key] = (raw == null) ? null : Number(raw);
  }
  const hit = WZ_RATES.find(row => WZ_RATE_KEYS.every(r => now[r.key] === row[r.col]));
  return hit ? hit.id : "keep";   // rates set by hand: offered as "Keep my rates"
}

/* ---------- open, close, first run ---------- */
function wzOpen(){
  wz.v = {}; wz.start = {}; wz.written = {}; wz.rateFrom = null;
  for (const id of Object.keys(WZ_FIELDS)){
    const val = wzRead(id);
    if (val != null){ wz.v[id] = val; wz.start[id] = val; }
  }
  wz.rate = wz.startRate = state.files["Rates.ini"] ? wzReadRate() : null;
  wz.preset = WZ_PRESETS.find(p => Object.keys(p.set).every(k => !(k in wz.v) || wz.v[k] === p.set[k]));
  wz.preset = wz.preset ? wz.preset.id : null;
  wz.step = 0; wz.dontShow = false; wz.open = true;
  wzRender();
}
function wzClose(){
  wz.open = false;
  const el = document.getElementById("wizard");
  if (el) el.remove();
}
async function wzMarkDone(){
  try{ localStorage.setItem("l2admin-setup-done", "1"); }catch(_){}
  if (state.mode !== "fs" || !state.dirHandle) return;
  try{
    const fh = await state.dirHandle.getFileHandle(WZ_MARKER, { create:true });
    const w = await fh.createWritable();
    await w.write("The first time setup guide of the config editor was finished or skipped here.\n" +
      "Delete this file to have the guide open by itself again the next time the editor opens.\n");
    await w.close();
  }catch(err){ console.warn("setup marker not written", err); }
}
async function wzExists(dir, path){
  try{
    let d = dir;
    for (let i = 0; i < path.length - 1; i++) d = await d.getDirectoryHandle(path[i]);
    await d.getFileHandle(path[path.length - 1]);
    return true;
  }catch(_){ return false; }
}
// Called after a game folder is opened. Opens the wizard only on a fresh install: no marker, and no world has run.
async function wzMaybeAutoOpen(){
  if (state.mode !== "fs" || !state.dirHandle || !state.files[WZ_LP]) return;
  if (await wzExists(state.dirHandle, [WZ_MARKER])) return;
  if (rememberedDir){
    for (const hop of [["log","LivingPopulation.json"], ["game","log","LivingPopulation.json"]]){
      if (await wzExists(rememberedDir, hop)) return;   // this world already ran: an existing player
    }
  }
  wzOpen();
}

/* ---------- actions ---------- */
function wzSet(id, val){ if (id in wz.v) wz.v[id] = val; wzRender(); }
function wzPickPreset(id){
  const p = WZ_PRESETS.find(x => x.id === id);
  wz.preset = id;
  for (const k of Object.keys(p.set)) if (k in wz.v) wz.v[k] = p.set[k];
  wzRender();
}
function wzWrite(val, type){
  if (type === "bool") return val ? "True" : "False";
  return String(val);
}
// A field the guide already wrote into the editor on a save that failed is written again on the next try, even when the choice went back to
// its starting value: the editor still holds the failed choice, and leaving it out saved that one (FPC-824).
function wzChanges(){
  const out = [];
  for (const id of Object.keys(WZ_FIELDS)){
    if (!(id in wz.v) || (wz.v[id] === wz.start[id] && !wz.written[id])) continue;
    const f = WZ_FIELDS[id];
    const show = f.show || (x => typeof x === "boolean" ? (x ? "On" : "Off") : String(x));
    if (wz.v[id] === wz.start[id] && getVal(f.file, f.key) === wzWrite(wz.v[id], f.type)) continue;
    out.push({ label:f.label, file:f.file, key:f.key, from:show(wz.start[id]), to:show(wz.v[id]), write:() => { setVal(f.file, f.key, wzWrite(wz.v[id], f.type)); wz.written[id] = true; } });
  }
  const changedRate = wz.rate != null && wz.rate !== "keep" && wz.rate !== wz.startRate;
  if (changedRate){
    const row = WZ_RATES.find(r => r.id === wz.rate);
    for (const r of WZ_RATE_KEYS){
      const from = getVal("Rates.ini", r.key);
      const to = String(row[r.col]);
      if (from != null && Number(from) === row[r.col]) continue;
      out.push({ label:r.label, file:"Rates.ini", key:r.key, from:from == null ? "-" : from, to, write:() => {
        if (!wz.rateFrom) wz.rateFrom = {};
        if (!(r.key in wz.rateFrom)) wz.rateFrom[r.key] = from;   // the value before the guide touched it, to put back if the choice is undone
        setVal("Rates.ini", r.key, to);
      } });
    }
  } else if (wz.rateFrom){
    // The rate choice went back to keeping the rates after a failed save: the rates the guide wrote are put back.
    for (const r of WZ_RATE_KEYS){
      if (!(r.key in wz.rateFrom) || wz.rateFrom[r.key] == null) continue;
      const now = getVal("Rates.ini", r.key);
      const back = wz.rateFrom[r.key];
      if (now === back) continue;
      out.push({ label:r.label, file:"Rates.ini", key:r.key, from:now == null ? "-" : now, to:back, write:() => setVal("Rates.ini", r.key, back) });
    }
  }
  return out;
}
// Writes the files first: only a save that worked closes the guide and marks setup as done. A failed save leaves the guide open
// (the error shows) so Save can be pressed again. Edits made in the editor before the guide opened are saved with it.
async function wzSave(){
  const changes = wzChanges();
  changes.forEach(c => c.write());
  buildTabs();
  refreshDirtyUI();
  const pending = dirtyFiles().length || psDirty() || bcDirty();
  if (pending && !(await saveAll())) return;
  wzClose();
  await wzMarkDone();
  if (!pending) toast("Setup done. Every choice matched your current settings, so no file changed.");
}
async function wzSkip(){
  wzClose();
  await wzMarkDone();
}
async function wzNotNow(){
  wzClose();
  if (wz.dontShow) await wzMarkDone();
}

/* ---------- drawing ---------- */
function wzCostTag(cost){
  const c = WZ_COST[cost];
  return c ? '<span class="wz-cost ' + c[1] + '">' + c[0] + '</span>' : "";
}
function wzOpts(id, list, cols){
  if (!(id in wz.v)) return "";
  return '<div class="wz-grid" style="grid-template-columns:repeat(' + cols + ',minmax(0,1fr))">' + list.map(o =>
    '<button type="button" class="wz-opt' + (wz.v[id] === o.val ? " on" : "") + '" data-set="' + id + '" data-val="' + escapeHtml(JSON.stringify(o.val)) + '">' +
    '<b>' + escapeHtml(o.label) + '</b>' + (o.sub ? '<span>' + escapeHtml(o.sub) + '</span>' : "") + '</button>').join("") + '</div>';
}
function wzQuestion(title, key, body){
  return '<div class="wz-q"><div class="wz-qt">' + escapeHtml(title) + ' <span class="wz-key">(' + escapeHtml(key) + ')</span></div>' + body + '</div>';
}
function wzToggles(list){
  return list.filter(t => t.id in wz.v).map(t => {
    const on = !!wz.v[t.id];
    return '<div class="wz-row"><div class="wz-rt"><b>' + escapeHtml(t.label) + '</b> <span class="wz-key">(' + escapeHtml(t.key || WZ_FIELDS[t.id].key) + ')</span>' +
      '<p>' + escapeHtml(t.sub) + '</p></div>' + (t.cost ? wzCostTag(t.cost) : "") +
      '<button type="button" class="wz-tg' + (on ? " on" : "") + '" role="switch" aria-checked="' + on + '" aria-label="' + escapeHtml(t.label) + '" data-toggle="' + t.id + '"><span></span></button></div>';
  }).join("");
}
function wzHead(title, text){
  return '<h2>' + escapeHtml(title) + '</h2><p class="wz-lead">' + escapeHtml(text) + '</p>';
}
function wzBody(){
  const v = wz.v;
  switch (wz.step){
  case 0:
    return '<h1>Welcome to your Living World</h1>' +
      '<p class="wz-lead">This server has hundreds of settings. This guide walks you through the few that change your game the most: how many bots your PC can carry, your rates, who fills the world, PvP and the living world features.</p>' +
      '<div class="wz-cards">' +
      '<div><b>About 2 minutes</b>7 short pages. Every page starts with your current settings already picked.</div>' +
      '<div><b>Nothing saved yet</b>Your files only change when you press Save on the last page.</div>' +
      '<div><b>Open it again later</b>The Setup guide button at the bottom of the sidebar brings this back any time.</div></div>' +
      '<label class="wz-check"><input type="checkbox" id="wzDontShow"' + (wz.dontShow ? " checked" : "") + '> Don\'t show this again when the editor opens</label>';
  case 1:
    return wzHead("Start from a preset", "Pick the one closest to your PC. It fills in the next pages, and you can still change each choice there.") +
      '<div class="wz-grid" style="grid-template-columns:repeat(3,minmax(0,1fr))">' + WZ_PRESETS.map(p =>
        '<button type="button" class="wz-opt wz-preset' + (wz.preset === p.id ? " on" : "") + '" data-preset="' + p.id + '">' +
        '<span class="wz-ph"><b>' + escapeHtml(p.name) + '</b>' + wzCostTag(p.cost) + '</span>' +
        '<span>' + escapeHtml(p.desc) + '</span><span class="wz-pl">' + p.lines.map(escapeHtml).join("<br>") + '</span></button>').join("") + '</div>' +
      '<p class="wz-note">Rates are not part of a preset: they are a matter of taste, so they get their own page.</p>';
  case 2:
    return wzHead("Your PC and the living bots", "Living bots are player like characters that level, shop, party and form clans on their own. Most of them run as a light background simulation. Only the ones near you become real characters.") +
      wzQuestion("Number of living bots", "PopulationSize", wzOpts("PopulationSize", [
        { val:150, label:"150", sub:"Quiet" }, { val:300, label:"300" }, { val:500, label:"500", sub:"Shipped" },
        { val:1000, label:"1000" }, { val:1500, label:"1500", sub:"Busy" }, { val:2000, label:"2000", sub:"Strong PC" }], 6)) +
      wzQuestion("Live bots near you at once", "HandoffMaxHotBots", wzOpts("HandoffMaxHotBots", [
        { val:25, label:"25", sub:"Lightest" }, { val:50, label:"50", sub:"Light" }, { val:100, label:"100", sub:"Busy hunting grounds" }, { val:0, label:"No limit", sub:"Every bot near you (shipped)" }], 4)) +
      wzQuestion("How new bots arrive", "ArrivalMode", wzOpts("ArrivalMode", [
        { val:"Fixed", label:"Steady waves", sub:"A small group is born every 20 minutes until the world is full. Shipped setting." },
        { val:"Natural", label:"Like a real launch", sub:"A big wave on opening day, then a trickle that fades, busier evenings and weekends." }], 2)) +
      wzToggles([{ id:"HandoffAllHot", cost:"heavy", label:"Every bot live, not only the ones near you", sub:"Every living bot is a real character in the world while you play. Looks best, costs the most by far. Leave off unless your PC is very strong." }]);
  case 3: {
    if (wz.rate == null) return wzHead("Rates", "Rates.ini was not found in this folder, so the rates are skipped.");
    const list = WZ_RATES.map(r => ({ id:r.id, label:r.label, sub:r.sub }));
    if (wz.startRate === "keep") list.unshift({ id:"keep", label:"Keep", sub:"My own rates" });
    const row = WZ_RATES.find(r => r.id === wz.rate);
    const table = row ? '<div class="wz-table">' + [
      ["Experience and skill points", "RateXp, RateSp", "x" + row.xp], ["How often items drop", "DeathDropChanceMultiplier", "x" + row.dc],
      ["How many of a stack drop", "DeathDropAmountMultiplier", "x" + row.da], ["Adena", "DropAmountMultiplierByItemId 57", "x" + row.ad],
      ["Spoil chance", "SpoilDropChanceMultiplier", "x" + row.sc], ["Spoil amount", "SpoilDropAmountMultiplier", "x" + row.sa],
      ["Quest XP, SP and adena", "RateQuestReward XP, SP, Adena", "x" + row.q], ["Quest items from monsters", "QuestItemDropAmountMultiplier", "x" + row.qi],
      ["Raid boss XP and SP", "BossRateXp, BossRateSp", row.boss === -1 ? "same" : "x" + row.boss]].map(r =>
        '<div><span>' + r[0] + '</span><code>' + r[1] + '</code><b>' + r[2] + '</b></div>').join("") + '</div>'
      : '<p class="wz-note">Your rates stay exactly as they are.</p>';
    return wzHead("Rates", "One pick sets experience, drops, adena, spoil and quest rewards together, so they stay in balance. The living bots level and earn by the same rates.") +
      '<div class="wz-grid" style="grid-template-columns:repeat(' + list.length + ',minmax(0,1fr))">' + list.map(o =>
        '<button type="button" class="wz-opt wz-c' + (wz.rate === o.id ? " on" : "") + '" data-rate="' + o.id + '"><b>' + o.label + '</b><span>' + o.sub + '</span></button>').join("") + '</div>' +
      table + '<p class="wz-note">Raid boss XP is held lower on fast rates so one boss kill does not give a dozen levels. Herbs, raid drops and the manor keep their rates; set them on the Drops &amp; Spoil page.</p>';
  }
  case 4:
    return wzHead("Who fills the world", "Living bots are the heart of the server. Phantoms are the older kind of bot: party recruits, support buddies and Olympiad nobles you call on.") +
      wzToggles([
        { id:"Enabled", key:"Enabled, module.ini", cost:"some", label:"Living bots", sub:"Player like bots that level, trade, party and found clans. Keep this on: it is what makes the world alive." },
        { id:"FakePlayerShoutRecruit", label:"Party shouts hire phantoms", sub:"On: shouting \"lfm healer\" hires a phantom at once. Off: living bots of that class nearby answer you instead, more like real players." },
        { id:"PhantomOlympiadEnabled", label:"Phantom Olympiad nobles", sub:"Nobles that log in when the Olympiad opens, so you always have opponents." },
        { id:"FakePlayerPartyExpShare", label:"Phantoms take a share of party XP", sub:"Off: you keep all the party XP. On: phantoms count in the split, like a real group." },
        { id:"FakePlayerTownCrowd", cost:"some", label:"Old town crowd", sub:"The older standing town bots and their stores. Off: towns are filled by the living bots alone. Most players leave this off." },
        { id:"PhantomFieldHunters", cost:"some", label:"Field phantoms", sub:"Extra phantom hunters placed in the fields. Off: the living bots do the hunting." }]);
  case 5:
    return wzHead("Phantom and live bot PvP", "Towns and peace zones are always safe. Pick how dangerous the fields should feel. The first three settings are for living bots, the last two for phantoms.") +
      wzQuestion("Living bots that kill other players", "BotPkChancePercent", wzOpts("BotPkChancePercent", [
        { val:0, label:"Never", sub:"No bot kills another player." },
        { val:5, label:"Rare", sub:"A few hot headed bots pick on weaker loners. Shipped." },
        { val:15, label:"Often", sub:"The fields feel dangerous." }], 3)) +
      wzToggles([
        { id:"BotPkPlayers", label:"Player killers may attack you too", sub:"Off: bots never start a fight with you, they only fight back. On: a red bot can come after you." },
        { id:"BotDuels", label:"Bots duel each other", sub:"Friendly duels in town, nothing lost or won." },
        { id:"PhantomPvpEnabled", label:"Phantoms and live bots fight", sub:"Phantoms defend themselves and their party, react to flagged players and answer duels. A living bot near you also needs this on to really attack: off, player killers only fight in the background simulation." },
        { id:"PhantomPvpOpenWorldGank", label:"Phantoms start fights", sub:"Rarely an aggressive phantom attacks a player near its level in the field. Never newbies." }]);
  case 6: {
    const cb = ["CommunityEnableBuffs", "CommunityEnableMultisells", "CommunityEnableTeleports"].filter(id => id in v);
    const cbOn = cb.length && cb.every(id => v[id]);
    return wzHead("Clans, market and comfort", "The living world features, and a few helpers that make solo play easier.") +
      wzQuestion("Living clans", "ClanCount in clans.ini", wzOpts("ClanCount", [
        { val:5, label:"5", sub:"A few" }, { val:15, label:"15", sub:"Shipped" }, { val:25, label:"25", sub:"Lots of rivals" }, { val:0, label:"Auto", sub:"One per 100 bots" }], 4)) +
      wzToggles([
        { id:"TownTalk", cost:"some", label:"Town conversations", sub:"Bots idling in town near you chat to each other in normal chat." },
        { id:"BotStalls", label:"Bot stalls", sub:"Living bots sell their loot from private stores in town." },
        { id:"BuyOrders", label:"Buy orders", sub:"Bots post what they want to buy, and you can sell to them." }]) +
      (cb.length ? '<div class="wz-row"><div class="wz-rt"><b>Board buffer, shops and teleports</b> <span class="wz-key">(CommunityEnableBuffs, Multisells, Teleports)</span><p>Alt+B services that save solo players a lot of walking.</p></div>' +
        '<button type="button" class="wz-tg' + (cbOn ? " on" : "") + '" role="switch" aria-checked="' + !!cbOn + '" aria-label="Board buffer, shops and teleports" data-cb="1"><span></span></button></div>' : "") +
      wzToggles([{ id:"EnableAutoPlay", label:"Auto play", sub:"The built in auto hunt for your own character." }]);
  }
  default: {
    const ch = wzChanges();
    const other = dirtyFiles().length;
    return wzHead("Ready to save", ch.length ? ch.length + (ch.length === 1 ? " setting changes." : " settings change.") + " Everything else keeps its current value." : "You kept every current setting.") +
      '<div class="wz-table wz-sum">' + (ch.length ? ch.map(c =>
        '<div><span>' + escapeHtml(c.label) + '</span><code>' + escapeHtml((state.files[c.file] && state.files[c.file].relPath) || c.file) + '</code><s>' + escapeHtml(c.from) + '</s><b>' + escapeHtml(c.to) + '</b></div>').join("")
        : '<p>Nothing needs to be written. Save just marks the setup as done.</p>') + '</div>' +
      (other ? '<p class="wz-note">You also have unsaved changes from the editor pages. Save writes those too.</p>' : "") +
      '<div class="wz-warn">Most of these are read at server start. If the server is running, restart it after saving.</div>';
  }
  }
}
function wzRender(){
  if (!wz.open) return;
  let el = document.getElementById("wizard");
  if (!el){
    el = document.createElement("div");
    el.id = "wizard"; el.className = "scrim wz-scrim";
    el.addEventListener("click", wzClick);
    el.addEventListener("change", e => { if (e.target.id === "wzDontShow") wz.dontShow = e.target.checked; });
    document.body.appendChild(el);
  }
  const s = wz.step;
  let dots = "";
  for (let i = 1; i <= WZ_LAST; i++) dots += '<i class="' + (i <= s ? "on" : "") + '"></i>';
  el.innerHTML = '<div class="dialog wz" role="dialog" aria-modal="true" aria-label="First time setup">' +
    '<div class="wz-top"><div class="wz-brand">First time setup</div><div class="wz-step">' + (s === 0 ? "Welcome" : "Step " + s + " of " + WZ_LAST) + '</div></div>' +
    '<div class="wz-dots">' + dots + '</div>' +
    '<div class="wz-body">' + wzBody() + '</div>' +
    '<div class="wz-foot">' +
    (s === 0 ? '<button type="button" class="btn btn-ghost" data-act="notnow">Not now, I\'ll set it up myself</button>'
             : '<button type="button" class="btn btn-ghost wz-skip" data-act="skip">Skip setup</button>') +
    '<span class="wz-sp"></span>' +
    (s > 0 ? '<button type="button" class="btn btn-ghost" data-act="back">Back</button>' : "") +
    '<button type="button" class="btn btn-primary" data-act="next">' + (s === 0 ? "Start setup" : s === WZ_LAST ? "Save and finish" : "Next") + '</button>' +
    '</div></div>';
  const body = el.querySelector(".wz-body");
  if (body) body.scrollTop = 0;
}
function wzClick(e){
  const b = e.target.closest("button");
  if (!b) return;
  if (b.dataset.set){ wzSet(b.dataset.set, JSON.parse(b.dataset.val)); return; }
  if (b.dataset.toggle){ wzSet(b.dataset.toggle, !wz.v[b.dataset.toggle]); return; }
  if (b.dataset.preset){ wzPickPreset(b.dataset.preset); return; }
  if (b.dataset.rate){ wz.rate = b.dataset.rate === "keep" ? "keep" : Number(b.dataset.rate); wzRender(); return; }
  if (b.dataset.cb){
    const ids = ["CommunityEnableBuffs", "CommunityEnableMultisells", "CommunityEnableTeleports"].filter(id => id in wz.v);
    const on = !ids.every(id => wz.v[id]);
    ids.forEach(id => { wz.v[id] = on; });
    wzRender(); return;
  }
  switch (b.dataset.act){
  case "notnow": wzNotNow(); break;
  case "skip": wzSkip(); break;
  case "back": wz.step = Math.max(0, wz.step - 1); wzRender(); break;
  case "next": if (wz.step === WZ_LAST) wzSave(); else { wz.step++; wzRender(); } break;
  }
}
if (typeof document.addEventListener === "function")
  document.addEventListener("keydown", e => { if (e.key === "Escape" && wz.open) wzNotNow(); });
