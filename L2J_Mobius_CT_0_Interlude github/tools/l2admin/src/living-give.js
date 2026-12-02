/* ============================================================
 * Living Population monitor: "Give item" (GM tool)
 * ------------------------------------------------------------
 * Opens from a bot's detail panel. Slot first: weapon, armor pieces, jewelry, supplies, adena, recipes (teaches them) or,
 * its bag. Then grade > type > item, a search box and an item id box, a count, and a plain sentence that
 * says what will happen. The default lists show what the server says the bot may take (the "legal" lists of its "give" object in
 * the snapshot, which the server writes only for bots the monitor asks about: opening the picker asks, in the "describe" list of
 * the request file); "Show everything" lifts that. The request goes into the "give" list of
 * LivingPopulation-requests.json; the server answers in LivingPopulation-give-results.json. Items come from
 * LivingPopulation-itemcatalog.json, which the module writes from the server's own item data, custom items included.
 * ============================================================ */
const LP_GIVE_RESULTS = "LivingPopulation-give-results.json";
const LP_GIVE_CATALOG = "LivingPopulation-itemcatalog.json";
// EAR1/RING1 are the right-hand paperdoll slots, EAR2/RING2 the left (PhantomLivingAdapter.livingGearOf). The game puts a new earring or
// ring in the left slot first when both are free, so a gift may land in the other slot of its pair; the bot's gear shows where it went.
const LP_GIVE_GEAR = [
  ["WEAPON", "Weapon", "WEAPON"], ["SHIELD", "Shield", "SHIELD"], ["HEAD", "Helmet", "HEAD"], ["CHEST", "Chest", "CHEST"],
  ["LEGS", "Legs", "LEGS"], ["GLOVES", "Gloves", "GLOVES"], ["FEET", "Boots", "FEET"], ["NECK", "Necklace", "NECK"],
  ["EAR1", "Earring (right)", "EAR"], ["EAR2", "Earring (left)", "EAR"], ["RING1", "Ring (right)", "RING"], ["RING2", "Ring (left)", "RING"]
];
const LP_GIVE_SUPPLIES = [["potion", "Potions"], ["shot", "Shots"], ["escape", "Scrolls of Escape"], ["arrow", "Arrows"]];
const LP_GIVE_GRADES = ["No grade", "D", "C", "B", "A", "S"];
const LP_GIVE_ARMOR_NAMES = { HEAVY: "Heavy", LIGHT: "Light", MAGIC: "Robe", NONE: "Any set" };
const LP_GIVE_MAX_LIST = 150;
const LP_GIVE_WAIT_MS = 60000; // how long after the snapshot moved on an unanswered request is given up
const LP_GIVE_STALE_MS = 30000; // a snapshot older than this: the server is taken to be off
const LP_GIVE_ASK_MS = 30000; // how long the picker waits for the describe answer before saying the server is not answering
const lpGive = { cat: null, catStamp: 0, g: null, sent: [], timer: null, asking: null, askTimer: null, waitMask: null };

// The bot card's and bot page's "Give item" button (lpOnClick sends data-lp-act="give" here); none while the bot is being removed.
function lpGiveButtonHtml(b){
  return lpState.removing.has(String(b.id)) ? '' : '<button type="button" data-lp-act="give" class="btn btn-ghost lp-btn">Give item</button>';
}
function lpGiveName(id){
  const it = lpGive.cat && lpGive.cat.byId[id];
  return it ? it.n : (id ? "item " + id : "");
}
// The server is taken to be off when its newest snapshot is old: then the picker works from that snapshot and the catalog.
function lpGiveOffline(){
  // The server's wall clock in the snapshot (writtenAt), else the file's own time (an older server in a browser), never generatedAt (sim time, which a sped-up run leaves ahead).
  const wrote = Number(lpState.data && lpState.data.writtenAt) || Number(lpState.snapFileTime) || 0;
  return wrote > 0 && Date.now() - wrote > LP_GIVE_STALE_MS;
}
function lpGiveMaxEnchant(b){
  // The bot's give data, else the item catalog's header (written at server start, so it is there with the server off); else null: no upper limit here, the server checks when it applies the gift.
  return Math.floor(Number(b && b.give && b.give.maxEnchant)) || Math.floor(Number(lpGive.cat && lpGive.cat.maxEnchant)) || null;
}
// Gear that can carry an enchant: given to an equip slot, or to a live bot's bag.
function lpGiveEnchantable(b, slot, item){
  return !!(item && slot && item.c === "g" && (slot.kind === "equip" || (slot.kind === "bag" && (b.hot || (b.give && b.give.bag)))));
}
function lpGiveEnchantOf(g){
  const n = Number(g.enchant);
  return Number.isFinite(n) ? n : 0;
}
// "+6 Sword" when the gift carries an enchant.
function lpGiveItemText(item, enchant){
  return (Number(enchant) > 0 ? "+" + Number(enchant) + " " : "") + item.n;
}
// The snapshot's worn gear for a slot when the bot has no give data (single slots only; the paired ones are unknown).
const LP_GIVE_DOLL_SLOT = { WEAPON: "weapon", SHIELD: "shield", HEAD: "head", LEGS: "legs", GLOVES: "gloves", FEET: "feet", NECK: "necklace" };
function lpGiveWornName(b, key){
  const eq = Array.isArray(b.equipment) ? b.equipment : [];
  const w = eq.find(x => String(x.slot) === LP_GIVE_DOLL_SLOT[key] || (key === "CHEST" && (String(x.slot) === "chest" || String(x.slot) === "full armor")));
  return w ? String(w.item) : null;
}
// What a bot has in a slot now, as text.
function lpGiveCurrent(b, slot){
  const give = b.give || {};
  if (slot.kind === "equip"){
    const id = give.gear && give.gear[slot.key];
    if (id) return lpGiveName(id);
    const worn = give.gear ? null : lpGiveWornName(b, slot.key);
    return worn || (give.gear ? "empty" : "unknown");
  }
  if (slot.kind === "adena") return lpNum(b.adena) + " adena";
  if (slot.kind === "supply"){
    if (slot.key === "potion") return lpNum(b.potions) + " potions";
    if (slot.key === "shot") return give.shotItem ? lpNum(give.shots) + " " + lpGiveName(give.shotItem) : "none";
    if (slot.key === "escape") return lpNum(b.escapes) + " scrolls";
    return Number(b.arrows) > 0 ? lpNum(b.arrows) + " " + lpGiveName(b.arrowItem) : "none";
  }
  if (slot.kind === "recipe") return (give.recipes ? give.recipes.length : 0) + " known";
  return Array.isArray(b.carried) ? b.carried.length + " kinds carried" : "";
}
// The slots to offer for a bot, with what it has there. Bag when the server says the bot keeps items ("bag" in its give object: a live bot,
// or a simulated one while the server keeps simulated bots' items).
function lpGiveSlots(b, offline){
  const slots = [];
  LP_GIVE_GEAR.forEach(s => slots.push({ key: s[0], label: s[1], kind: "equip", gk: s[2] }));
  LP_GIVE_SUPPLIES.forEach(s => slots.push({ key: s[0], label: s[1], kind: "supply" }));
  slots.push({ key: "adena", label: "Adena", kind: "adena" });
  slots.push({ key: "recipe", label: "Recipes (teach)", kind: "recipe" });
  slots.push({ key: "bag", label: "Bag", kind: "bag", off: !(b.hot || (b.give && b.give.bag) || offline), offWhy: "This server keeps no items for simulated bots. Make it live (.livingpop hot <name>) to fill its bag." });
  slots.forEach(s => { s.now = lpGiveCurrent(b, s) + (offline ? " (at last snapshot)" : ""); });
  return slots;
}
// The narrowing step after grade: weapon type, armor kind, or the recipe book. null when the slot has none.
function lpGiveTypes(slot, e){
  if (slot.kind === "equip"){
    if (slot.gk === "WEAPON") return [String(e.t)];
    if (slot.gk === "CHEST" || slot.gk === "LEGS") return [String(e.t)];
    if (slot.gk === "HEAD" || slot.gk === "GLOVES" || slot.gk === "FEET") return String(e.t).split("|");
    return null;
  }
  if (slot.kind === "recipe") return [e.d ? "Dwarven" : "Common"];
  if (slot.kind === "bag") return [{ g: "Gear", r: "Recipes", s: "Supplies", o: "Other" }[e.c] || "Other"];
  return null;
}
function lpGiveTypeLabel(slot, t){
  if (slot.kind === "equip" && slot.gk !== "WEAPON") return LP_GIVE_ARMOR_NAMES[t] || t;
  if (slot.kind === "equip") return t.charAt(0) + t.slice(1).toLowerCase();
  return t;
}
// Every catalog item that could go in the slot: by default only what the server says this bot may take (the "legal" lists of its "give"
// object, worked out by the same rules that apply the gift), everything of that kind with showAll. The picker keeps no rules of its own.
function lpGiveCandidates(b, slot, showAll){ // showAll also when there is no give data (a server that is off sends none): only the running server works the legal lists out
  if (!lpGive.cat) return [];
  const give = b.give || {};
  const legal = new Set(slot.kind === "equip" ? ((give.legal || {})[slot.gk] || []) : slot.kind === "supply" ? (give.supplies || []) : slot.kind === "recipe" ? (give.recipeLegal || []) : []);
  return lpGive.cat.items.filter(e => {
    if (slot.kind === "equip"){ if (e.c !== "g" || e.k !== slot.gk) return false; }
    else if (slot.kind === "supply"){ if (e.c !== "s" || e.y !== slot.key) return false; }
    else if (slot.kind === "recipe"){ if (e.c !== "r") return false; }
    else return slot.kind === "bag";
    return showAll || legal.has(e.i);
  });
}
function lpGiveGradesOf(list){
  const have = new Set(list.map(e => e.c === "r" ? e.pg : e.g));
  return [...have].sort((a, b) => b - a);
}
// The list after the grade and type steps and the search box, best grade first.
function lpGiveFilter(slot, list, grade, type, search){
  const q = String(search || "").trim().toLowerCase();
  return list.filter(e => {
    if (grade !== "" && (e.c === "r" ? e.pg : e.g) !== Number(grade)) return false;
    if (type !== ""){ const t = lpGiveTypes(slot, e); if (!t || t.indexOf(type) < 0) return false; }
    return !q || e.n.toLowerCase().indexOf(q) >= 0 || String(e.i) === q;
  }).sort((a, b) => ((b.c === "r" ? b.pg : b.g) - (a.c === "r" ? a.pg : a.g)) || a.n.localeCompare(b.n));
}
// The sentence under the picker: exactly what Give will do.
function lpGiveSentence(b, slot, item, count, enchant){
  if (!slot) return "";
  const n = lpNum(count);
  if (slot.kind === "adena") return "Gives " + b.name + " " + n + " adena (it has " + lpNum(b.adena) + ").";
  if (!item) return "Pick an item.";
  const give = b.give || {};
  if (slot.kind === "equip"){
    // What it takes off goes to its bag, with its enchant and augmentation; it is plain gear the bot's own rules may swap later (the server's rule: GiveItems.wearCold).
    const gear = give.gear || {};
    const pair = { EAR1: "EAR2", EAR2: "EAR1", RING1: "RING2", RING2: "RING1" }[slot.key];
    const off = [];
    if (gear[slot.key] && !(pair && !gear[pair])) off.push(lpGiveName(gear[slot.key])); // with the other side of the pair free it goes there
    if (slot.key === "WEAPON" && item.h && gear.SHIELD) off.push(lpGiveName(gear.SHIELD));
    if (slot.key === "CHEST" && item.f && gear.LEGS) off.push(lpGiveName(gear.LEGS));
    return "Equips " + lpGiveItemText(item, enchant) + " on " + b.name + "" + (off.length ? "; " + off.join(", ") + (off.length > 1 ? " go" : " goes") + " to its bag" : "") + ".";
  }
  if (slot.kind === "supply"){
    let extra = "";
    if (slot.key === "shot" && give.shotItem && give.shotItem !== item.i && Number(give.shots) > 0) extra = " (replaces its " + lpNum(give.shots) + " " + lpGiveName(give.shotItem) + ")";
    if (slot.key === "arrow" && Number(b.arrows) > 0 && b.arrowItem !== item.i) extra = " (replaces its " + lpNum(b.arrows) + " " + lpGiveName(b.arrowItem) + ")";
    return "Gives " + b.name + " " + n + " " + item.n + extra + ".";
  }
  if (slot.kind === "recipe"){
    const known = (give.recipes || []).indexOf(item.i) >= 0 ? " It already knows this one." : "";
    const how = b.hot ? "through the game's own recipe book (same checks as using the item)" : "in the crafting model; it uses it on its next craft decision";
    return "Teaches " + b.name + " " + item.n + (item.pn ? " (makes " + item.pn + ")" : "") + " " + how + "." + known;
  }
  // Bag items are plain items the bot sells or uses. Gear is weighed at once by the bot's own bag look (simulated: wearSaved; live: wearPickedUp, unless in a fight).
  if (!b.hot && item.c === "s") return "Gives " + b.name + " " + n + " " + item.n + " (to its supplies, as the supply slots do)."; // GiveItems.coldKind: not into its bag
  if (item.c !== "g") return "Puts " + n + " " + item.n + " in " + b.name + "'s bag.";
  return "Puts " + n + " " + lpGiveItemText(item, enchant) + " in " + b.name + "'s bag, and wears it at once if it beats what it wears.";
}
function lpGiveEntry(b, slot, item, count, force, enchant){
  if (!slot || (slot.kind !== "adena" && !item)) return null;
  const e = { id: "g" + Date.now().toString(36) + Math.random().toString(36).slice(2, 6), bot: Number(b.id), name: String(b.name),
    kind: slot.kind === "equip" ? "EQUIP" : slot.kind === "supply" ? "SUPPLY" : slot.kind === "adena" ? "ADENA" : slot.kind === "recipe" ? "RECIPE" : "BAG",
    count: slot.kind === "equip" || slot.kind === "recipe" ? 1 : Math.floor(Number(count)), force: !!force };
  if (slot.kind === "equip") e.slot = slot.key;
  if (slot.kind !== "adena") e.item = item.i;
  if (lpGiveEnchantable(b, slot, item)) e.enchant = Math.floor(Number(enchant)) || 0;
  return e;
}
function lpGiveMaxCount(slot, item){
  if (slot.kind === "adena") return 2000000000;
  if (slot.kind === "bag" && item && !item.s) return 20;
  return 1000000;
}

// ---- reading the catalog and the answers ----
async function lpGiveLoadCatalog(){
  const dir = lpState.logDir;
  if (!dir) return "Open your game folder (top of the page) so the monitor can reach the server's log folder.";
  try{
    const file = await (await dir.getFileHandle(LP_GIVE_CATALOG)).getFile();
    if (lpGive.cat && lpGive.catStamp === file.lastModified) return null;
    const data = JSON.parse(await file.text());
    const byId = {};
    (data.items || []).forEach(e => { byId[e.i] = e; });
    lpGive.cat = { items: data.items || [], byId, maxEnchant: data.maxEnchant }; // maxEnchant: the server's limit, absent in a catalog an older module wrote
    lpGive.catStamp = file.lastModified;
    return null;
  }catch(err){
    return (err && err.name === "NotFoundError") ? "No item catalog yet. The module writes it at start (GiveItems in its settings); start the server once with this version." : "The item catalog could not be read.";
  }
}
// The newest snapshot's stamp, and since when (on this page's clock) it has been the newest.
function lpGiveSnapNow(){
  const gen = Number(lpState.data && lpState.data.generatedAt) || 0;
  if (gen !== lpGive.snapGen){ lpGive.snapGen = gen; lpGive.snapSeen = Date.now(); }
  return gen;
}
// True once the server has written a newer snapshot than the one `since` was taken at, and that was a minute ago (so it has read the
// request file meanwhile). A server that is off writes none, so a request waits for its next start.
function lpGiveTimedOut(since){
  const gen = lpGiveSnapNow();
  if (!(gen > since)) return false;
  if (!lpGive.moved) lpGive.moved = {};
  const key = String(since);
  if (!lpGive.moved[key]) lpGive.moved[key] = lpGive.snapSeen;
  return Date.now() - lpGive.moved[key] >= LP_GIVE_WAIT_MS;
}
// After each snapshot (and every 1.5 s while the picker is open): answers to gifts, the give data a picker waits for, and give-ups.
async function lpCheckGive(){
  lpGiveSnapNow();
  const ask = lpGive.asking;
  if (ask){
    const b = lpBotById(ask.id);
    if (b && b.give && b.name === ask.name){ lpGiveStopWaiting(); lpOpenGive(b); }
    else if (lpGiveTimedOut(ask.snap)){
      lpGiveStopWaiting();
      toast("The server did not send give data for " + ask.name + " a minute after it read newer data. Is GiveItems on in the module settings, and is the module up to date?", true);
    }
  }
  const g = lpGive.g;
  if (g && g.mask && g.mask.isConnected){
    const fresh = lpBotById(g.b.id);
    if (fresh && fresh !== g.b && fresh.give && fresh.name === g.b.name){
      const seen = b => JSON.stringify([b.give, b.adena, b.potions, b.escapes, b.arrows, b.arrowItem, b.hot]);
      const changed = seen(fresh) !== seen(g.b);
      g.b = fresh;
      if (changed) lpGiveRender(g); // what a gift changed; an unchanged bot keeps the picker as it is (and the search box its focus)
    }
  }
  const waiting = lpGive.sent.filter(s => s.state === "waiting");
  const dir = lpState.logDir;
  if (!waiting.length || !dir) return;
  let results = null;
  try{ results = JSON.parse(await (await (await dir.getFileHandle(LP_GIVE_RESULTS)).getFile()).text()).results || []; }catch(_){ results = []; }
  const byId = {};
  results.forEach(r => { byId[r.id] = r; });
  let changed = false;
  waiting.forEach(s => {
    const r = byId[s.id];
    if (r){
      s.state = r.status === "ok" ? "ok" : "refused";
      s.message = r.message;
      toast(r.message, r.status !== "ok");
      changed = true;
    } else if (lpGiveTimedOut(s.snap)){
      s.state = "refused";
      s.message = "No answer from the server a minute after it read newer data; the request was lost. Check the bot before giving again.";
      toast(s.message, true);
      changed = true;
    }
  });
  if (changed && lpGive.g && lpGive.g.render) lpGive.g.render();
}
// Adds to the request file the server reads, keeping whatever else waits in it. False (after a toast) when it cannot.
// Drops the gifts the server has answered (in its results file, or shown answered here) from a request read for writing back: the server
// may have taken the file between this page's read and write, and a restart forgets the ids it applied, so it would apply them again.
async function lpDropAnsweredGives(dir, req){
  if (!Array.isArray(req.give) || !req.give.length) return;
  const done = new Set(lpGive.sent.filter(s => s.state !== "waiting").map(s => String(s.id)));
  try{ (JSON.parse(await (await (await dir.getFileHandle(LP_GIVE_RESULTS)).getFile()).text()).results || []).forEach(r => done.add(String(r.id))); }catch(_){ /* no answers yet */ }
  req.give = req.give.filter(e => !(e && done.has(String(e.id))));
}
async function lpAddRequest(add){
  const dir = lpState.logDir;
  if (!dir){ toast("Open your game folder first (top of the page), so the monitor can reach the server's log folder.", true); return false; }
  const req = await lpReadRequestFile(dir);
  if (!req) return false;
  await lpDropAnsweredGives(dir, req);
  add(req);
  const w = await (await dir.getFileHandle(LP_REQ_FILE, { create: true })).createWritable();
  await w.write(JSON.stringify(req));
  await w.close();
  return true;
}
function lpPutGive(entry){
  return lpAddRequest(req => { req.give = (Array.isArray(req.give) ? req.give : []).concat([entry]); });
}
// Asks the server to put the bot's give data in the next snapshots; the picker opens when it is there (lpCheckGive).
async function lpAskGive(b){
  if (lpGive.asking && lpGive.asking.id === String(b.id)){ toast("Still waiting for the server's give data for " + b.name + ".", false); return; }
  let ok = false;
  try{ ok = await lpAddRequest(req => { req.describe = (Array.isArray(req.describe) ? req.describe : []).filter(d => String(d.id) !== String(b.id)).concat([{ id: Number(b.id), name: String(b.name) }]); }); }
  catch(err){ toast("Could not write the request: " + err.message, true); return; }
  if (!ok) return;
  lpGive.asking = { id: String(b.id), name: String(b.name), snap: lpGiveSnapNow() };
  const id = lpGive.asking.id;
  lpGive.waitMask = psModal("Give item to " + b.name, '<p id="lpGiveWait">Waiting for the server&hellip;</p>', null, null);
  clearTimeout(lpGive.askTimer);
  lpGive.askTimer = setTimeout(() => { // no snapshot carrying the bot yet
    if (!lpGive.asking || lpGive.asking.id !== id) return;
    const msg = "The server isn't answering: is it running? Your request waits in the requests file and applies when it does.";
    const el = lpGive.waitMask && lpGive.waitMask.querySelector("#lpGiveWait");
    if (el) el.textContent = msg; else toast(msg, true);
  }, LP_GIVE_ASK_MS);
}
// The picker is opening (or the wait is given up): drop the wait state.
function lpGiveStopWaiting(){
  lpGive.asking = null;
  clearTimeout(lpGive.askTimer);
  if (lpGive.waitMask){ lpGive.waitMask.remove(); lpGive.waitMask = null; }
}

// ---- the picker ----
function lpDd(name, options, value, open, disabled){
  const cur = options.find(o => String(o.value) === String(value)) || options[0] || { label: "-" };
  return '<div class="lp-dd' + (open === name ? ' open' : '') + '"><button type="button" class="lp-dd-btn" data-dd="' + name + '"' + (disabled ? ' disabled' : '') + '>' +
    '<span>' + escapeHtml(cur.label) + '</span>' + (cur.sub ? '<small>' + escapeHtml(cur.sub) + '</small>' : '') + '<i>&#9662;</i></button>' +
    (open === name ? '<div class="lp-dd-menu">' + options.map(o => '<button type="button" class="lp-dd-it' + (String(o.value) === String(value) ? ' sel' : '') + (o.off ? ' off' : '') + '" data-dd-name="' + name + '" data-dd-val="' + escapeHtml(String(o.value)) + '">' +
      '<span>' + escapeHtml(o.label) + '</span>' + (o.sub ? '<small>' + escapeHtml(o.sub) + '</small>' : '') + '</button>').join('') + '</div>' : '') + '</div>';
}
function lpOpenGive(b){
  if (!b) return;
  const offline = lpGiveOffline();
  if (!b.give && !offline){ lpAskGive(b); return; } // the server describes only the bots the monitor asks about; a server that is off cannot, so the picker works from the last snapshot
  if (lpGive.g && lpGive.g.mask && lpGive.g.mask.isConnected) return; // one picker at a time
  const g = { b, slotKey: "WEAPON", grade: "", type: "", search: "", item: null, count: 1, enchant: 0, showAll: false, open: null, offline };
  lpGive.g = g;
  lpGiveLoadCatalog().then(problem => {
    g.problem = problem;
    const mask = psModal("Give item to " + b.name, '<div id="lpGiveBody"></div>', null, () => { lpGiveSend(g); return false; }, "Give");
    g.mask = mask;
    mask.querySelector(".ps-modal").classList.add("lp-give-modal");
    mask.querySelector("[data-x]").textContent = "Close";
    g.render = () => lpGiveRender(g);
    mask.addEventListener("click", ev => lpGiveClick(g, ev));
    mask.addEventListener("input", ev => lpGiveInput(g, ev));
    clearInterval(lpGive.timer);
    lpGive.timer = setInterval(() => { if (!mask.isConnected){ clearInterval(lpGive.timer); lpGive.g = null; return; } lpCheckGive(); }, 1500);
    lpGiveRender(g);
  });
}
function lpGiveSlot(g){ return lpGiveSlots(g.b, g.offline).find(s => s.key === g.slotKey); }
function lpGiveList(g){
  const slot = lpGiveSlot(g);
  const cands = lpGiveCandidates(g.b, slot, g.showAll || g.offline || !g.b.give);
  return { slot, cands, shown: lpGiveFilter(slot, cands, g.grade, g.type, g.search) };
}
function lpGiveRender(g){
  const body = g.mask && g.mask.querySelector("#lpGiveBody");
  if (!body) return;
  const b = g.b, slot = lpGiveSlot(g);
  const { cands } = lpGiveList(g);
  const slotOpts = lpGiveSlots(b, g.offline).map(s => ({ value: s.key, label: s.label, sub: s.off ? "no items kept" : s.now, off: s.off }));
  const grades = [{ value: "", label: "Any grade" }].concat(lpGiveGradesOf(cands).map(x => ({ value: x, label: LP_GIVE_GRADES[x] || String(x) })));
  const typeSet = new Set();
  cands.forEach(e => (lpGiveTypes(slot, e) || []).forEach(t => typeSet.add(t)));
  const typeLabel = slot.kind === "recipe" ? "Recipe book" : slot.gk === "WEAPON" ? "Weapon type" : slot.kind === "equip" ? "Armor kind" : "Kind";
  const types = [{ value: "", label: "Any" }].concat([...typeSet].sort().map(t => ({ value: t, label: lpGiveTypeLabel(slot, t) })));
  const hasType = typeSet.size > 0;
  const stale = lpState.data && lpState.data.generatedAt && !g.offline && (Date.now() - Number(lpState.data.generatedAt) > 60000);
  const needCount = slot.kind === "supply" || slot.kind === "adena" || slot.kind === "bag";
  body.innerHTML =
    '<p class="lp-give-who">' + escapeHtml(b.name) + ' &#183; Lv ' + escapeHtml(String(b.level)) + ' ' + escapeHtml(lpClassName(b.classId)) + ' &#183; ' + (b.hot ? 'live (a real character)' : 'simulated') + '</p>' +
    (g.offline ? '<p class="lp-give-warn">The server looks off (the snapshot is old). Showing what the bot wore at the last snapshot, and every item: only the running server works out what this bot may take. A gift is queued and applies when the server starts.</p>' : '') +
    (stale ? '<p class="lp-give-warn">The server looks off (the snapshot is old). Requests wait in the file and are applied at the next start.</p>' : '') +
    (g.problem ? '<p class="lp-give-warn">' + escapeHtml(g.problem) + '</p>' : '') +
    '<div class="lp-give-row"><label>Slot</label>' + lpDd("slot", slotOpts, g.slotKey, g.open) + '</div>' +
    (slot.off ? '<p class="lp-give-warn">' + escapeHtml(slot.offWhy) + '</p>' : '') +
    (slot.kind === "adena" ? '' :
      '<div class="lp-give-row"><label>Grade</label>' + lpDd("grade", grades, g.grade, g.open) +
      (hasType ? '<label class="lp-give-l2">' + typeLabel + '</label>' + lpDd("type", types, g.type, g.open) : '') + '</div>' +
      '<div class="lp-give-row"><label>Search</label><input type="search" id="lpGiveSearch" placeholder="Type to search the list..." autocomplete="off" value="' + escapeHtml(g.search) + '">' +
      '<label class="lp-give-l2">Item id</label><input type="number" id="lpGiveId" min="1" placeholder="id" value="' + (g.item ? escapeHtml(String(g.item.i)) : '') + '"></div>' +
      '<div id="lpGiveList" class="lp-give-list"></div>') +
    '<div class="lp-give-row" id="lpGiveEnchRow" hidden><label>Enchant</label><input type="number" id="lpGiveEnchant" min="0" step="1" value="' + escapeHtml(String(g.enchant)) + '"></div>' +
    '<div class="lp-give-row">' + (needCount ? '<label>Count</label><input type="number" id="lpGiveCount" min="1" value="' + escapeHtml(String(g.count)) + '">' : '') +
      '<label class="lp-give-check"><input type="checkbox" id="lpGiveAll"' + (g.showAll ? ' checked' : '') + '> Show everything (lifts the class, level and grade filters)</label></div>' +
    '<div id="lpGiveSentence" class="lp-give-sentence"></div><div id="lpGiveSent" class="lp-give-sent"></div>';
  lpGiveRenderList(g);
}
function lpGiveRenderList(g){
  const slot = lpGiveSlot(g), body = g.mask.querySelector("#lpGiveBody");
  const list = body.querySelector("#lpGiveList");
  if (list){
    const { cands, shown } = lpGiveList(g);
    list.innerHTML = shown.length ? shown.slice(0, LP_GIVE_MAX_LIST).map(e =>
      '<button type="button" class="lp-give-it' + (g.item && g.item.i === e.i ? ' sel' : '') + '" data-give-item="' + e.i + '">' + lpIconHtml(e.i, e.n, 24) + '<b>' + escapeHtml(LP_GIVE_GRADES[e.c === "r" ? e.pg : e.g] || "") + '</b><span>' + escapeHtml(e.n) + (e.pn ? ' <small>makes ' + escapeHtml(e.pn) + ', level ' + e.l + (e.r ? ', ' + e.r + '%' : '') + '</small>' : '') + '</span><em>#' + e.i + '</em></button>').join('') +
      (shown.length > LP_GIVE_MAX_LIST ? '<p class="lp-muted">' + (shown.length - LP_GIVE_MAX_LIST) + ' more. Type in the search box to narrow it.</p>' : '')
      : '<p class="lp-muted">' + (cands.length ? 'Nothing matches.' : (lpGive.cat ? 'Nothing here for this bot. Show everything lifts the filters.' : 'No item catalog loaded.')) + '</p>';
  }
  const enchantable = lpGiveEnchantable(g.b, slot, g.item);
  const row = body.querySelector("#lpGiveEnchRow");
  if (row){
    row.hidden = !enchantable;
    const box = row.querySelector("#lpGiveEnchant");
    const top = lpGiveMaxEnchant(g.b);
    if (box){ if (top) box.max = String(top); else box.removeAttribute("max"); }
  }
  const sentence = body.querySelector("#lpGiveSentence");
  if (sentence) sentence.textContent = lpGiveSentence(g.b, slot, g.item, g.count, enchantable ? lpGiveEnchantOf(g) : 0);
  const sent = body.querySelector("#lpGiveSent");
  if (sent) sent.innerHTML = lpGive.sent.slice(0, 6).map(s => '<div class="lp-give-' + s.state + '">' + escapeHtml(s.state === "waiting" ? (s.queued ? "Queued: applies when the server starts: " : "Waiting for the server: ") + s.text : (s.state === "ok" ? "Done: " : "Refused: ") + s.message) + '</div>').join('');
}
function lpGiveClick(g, ev){
  const t = ev.target;
  const btn = t.closest("[data-dd]");
  if (btn){ g.open = (g.open === btn.dataset.dd) ? null : btn.dataset.dd; lpGiveRender(g); return; }
  const it = t.closest("[data-dd-name]");
  if (it){
    const name = it.dataset.ddName, val = it.dataset.ddVal;
    if (name === "slot"){
      if (it.classList.contains("off")){ toast(lpGiveSlot(g).offWhy || "Not for this bot.", true); } else { g.slotKey = val; g.grade = ""; g.type = ""; g.search = ""; g.item = null; }
    } else if (name === "grade"){ g.grade = val; g.type = ""; } else { g.type = val; }
    g.open = null;
    lpGiveRender(g);
    return;
  }
  const pick = t.closest("[data-give-item]");
  if (pick){ g.item = lpGive.cat.byId[Number(pick.dataset.giveItem)] || null; g.mask.querySelector("#lpGiveId").value = g.item ? g.item.i : ""; lpGiveRenderList(g); return; }
  if (g.open && !t.closest(".lp-dd")){ g.open = null; lpGiveRender(g); }
}
function lpGiveInput(g, ev){
  const t = ev.target;
  if (t.id === "lpGiveSearch"){ g.search = t.value; lpGiveRenderList(g); }
  else if (t.id === "lpGiveCount"){ g.count = t.value; lpGiveRenderList(g); }
  else if (t.id === "lpGiveEnchant"){ g.enchant = t.value; lpGiveRenderList(g); }
  else if (t.id === "lpGiveAll"){ g.showAll = t.checked; g.grade = ""; g.type = ""; g.item = null; lpGiveRender(g); }
  else if (t.id === "lpGiveId"){
    const id = Math.floor(Number(t.value));
    g.item = (id > 0) ? (lpGive.cat && lpGive.cat.byId[id]) || { i: id, n: "item " + id, g: 0, s: 1, unknown: true } : null;
    lpGiveRenderList(g);
  }
}
async function lpGiveSend(g){
  const slot = lpGiveSlot(g);
  if (slot.off){ toast(slot.offWhy, true); return; }
  const n = Math.floor(Number(g.count));
  const max = lpGiveMaxCount(slot, g.item);
  if ((slot.kind === "supply" || slot.kind === "adena" || slot.kind === "bag") && !(n >= 1 && n <= max)){ toast("The count must be 1 to " + lpNum(max) + ".", true); return; }
  const enchantable = lpGiveEnchantable(g.b, slot, g.item);
  const enchant = enchantable ? lpGiveEnchantOf(g) : 0;
  const maxEnchant = lpGiveMaxEnchant(g.b);
  if (enchantable && !(Number.isInteger(enchant) && enchant >= 0 && (!maxEnchant || enchant <= maxEnchant))){ toast("The enchant must be a whole number from 0" + (maxEnchant ? " to " + maxEnchant : "") + ".", true); return; }
  const entry = lpGiveEntry(g.b, slot, g.item, g.count, g.showAll, enchant);
  if (!entry){ toast("Pick an item first.", true); return; }
  try{
    if (!(await lpPutGive(entry))) return;
  }catch(err){ toast("Could not write the request: " + err.message, true); return; }
  const offline = lpGiveOffline();
  lpGive.sent.unshift({ id: entry.id, state: "waiting", queued: offline, text: lpGiveSentence(g.b, slot, g.item, g.count, enchant), snap: lpGiveSnapNow() });
  if (offline) toast("Queued: applies when the server starts.", false);
  lpGive.sent.length = Math.min(lpGive.sent.length, 20);
  lpGiveRenderList(g);
}
