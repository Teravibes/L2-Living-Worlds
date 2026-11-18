/* ==========================================================================
 * Bot navigation layers for the Population map: the Living Population module's
 * hunting zones (zones.xml; every area of a ground is a zone of its own, the
 * sub-zones), town walks (town_walks.xml) and quest places (quest_places.xml),
 * read from game/modules/living-population/data, the files the server reads
 * (ZoneCatalog, TownWalks, QuestBook).
 *
 * The files are edited line by line: these files hold one tag per line, and a
 * line nobody changed is written back byte for byte, so load -> save with no
 * edit gives the same bytes. A file laid out any other way is refused, never
 * guessed at.
 * ======================================================================== */
const BNAV_FILES = { zones: "zones.xml", walks: "town_walks.xml", places: "quest_places.xml" };
const BNAV_RENAMES = "zone_renames.tsv";
// The map's edits, also saved here: tools/build_living_zones.py and build_living_quests.py apply them on every run (after
// OVERRIDES), so a rebuild of the generated files keeps them. town_walks.xml is hand-written (no builder), it needs no edits file.
const BNAV_EDITS = "map_edits.json", BNAV_KIDS = ["entrance", "teleport", "spot", "monster"];
// The cold-combat table (tools/combat_sim/build_zone_combat.py) names zones in column 2 of these rows.
const BNAV_COMBAT = "zone_combat.tsv", BNAV_COMBAT_ROWS = new Set(["ZONE", "REST", "ZUNDEAD"]);
// The zone review page's flags, same thresholds: THIN in tools/zone_review/build_zone_review.py and LONG_WALK in
// tools/build_living_zones.py. Its other flags (wide level spread, split only by distance) need parts.json, not shown here.
const BNAV_THIN = 10, BNAV_LONG_WALK = 25000;
const BNAV_ZONE_FIELDS = ["name", "ground", "minLevel", "maxLevel", "mobLevel", "description", "questMin", "questLast", "starterRace", "signs"];
const BNAV_ZONE_REQUIRED = ["name", "ground", "minLevel", "maxLevel"];
// A link from the zone review page (#navzone=<zone name>) opens the Population map on that zone once a folder is loaded.
if (typeof location !== "undefined" && /^#navzone=/.test(location.hash)) window.__bnavPendingZone = decodeURIComponent(location.hash.slice(9));

function bnavDecode(s){
  return String(s).replace(/&(lt|gt|quot|apos|amp|#\d+|#x[0-9a-fA-F]+);/g, (m, n) =>
    n === "lt" ? "<" : n === "gt" ? ">" : n === "quot" ? '"' : n === "apos" ? "'" : n === "amp" ? "&" :
    String.fromCodePoint(n[1] === "x" ? parseInt(n.slice(2), 16) : parseInt(n.slice(1), 10)));
}
function bnavEncode(s){ return String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&apos;"); }

// Parse a one-tag-per-line XML file into a tree that remembers every line as read.
function bnavParse(text){
  const eol = text.indexOf("\r\n") >= 0 ? "\r\n" : "\n";
  const doc = { eol, children: [] };
  const stack = [doc];
  let inComment = false;
  const ELEM = /^(\s*)<([A-Za-z_][\w.-]*)((?:\s+[\w:.-]+="[^"]*")*)\s*(\/?)>(.*)$/;
  const CLOSE = /^\s*<\/([A-Za-z_][\w.-]*)>\s*$/;
  text.split(eol).forEach((line, i) => {
    const top = stack[stack.length - 1];
    const t = line.trim();
    if (inComment || t === "" || t.startsWith("<?") || t.startsWith("<!--")){
      if (inComment){ if (line.includes("-->")) inComment = false; }
      else if (t.startsWith("<!--") && !t.includes("-->")) inComment = true;
      top.children.push({ text: line });
      return;
    }
    let m = CLOSE.exec(line);
    if (m){
      const node = stack.pop();
      if (!stack.length || node.tag !== m[1]) throw new Error("line " + (i + 1) + ": </" + m[1] + "> closes nothing open");
      node.closeRaw = line;
      return;
    }
    m = ELEM.exec(line);
    if (!m || !/^\s*(<!--.*-->\s*)?$/.test(m[5])) throw new Error("line " + (i + 1) + ": not one tag on its own line, edit this file by hand");
    const node = { tag: m[2], indent: m[1], attrs: [...m[3].matchAll(/([\w:.-]+)="([^"]*)"/g)].map(a => [a[1], a[2]]),
      self: m[4] === "/", tail: m[5], raw: line, closeRaw: null, children: [] };
    top.children.push(node);
    if (!node.self) stack.push(node);
  });
  if (stack.length !== 1) throw new Error("<" + stack[stack.length - 1].tag + "> is never closed");
  if (inComment) throw new Error("a comment is never closed");
  return doc;
}
function bnavLine(n){ return n.indent + "<" + n.tag + n.attrs.map(a => " " + a[0] + '="' + a[1] + '"').join("") + (n.self ? " />" : ">") + n.tail; }
function bnavSerialize(doc){
  const out = [];
  const walk = parent => parent.children.forEach(c => {
    if ("text" in c){ out.push(c.text); return; }
    out.push(c.raw != null ? c.raw : bnavLine(c));
    if (!c.self){ walk(c); out.push(c.closeRaw != null ? c.closeRaw : c.indent + "</" + c.tag + ">"); }
  });
  walk(doc);
  return out.join(doc.eol);
}

function bnavRoot(doc){ return doc.children.find(c => c.tag); }
function bnavEls(n, tag){ return n.children.filter(c => c.tag === tag); }
function bnavGet(n, k){ const a = n.attrs.find(x => x[0] === k); return a ? bnavDecode(a[1]) : ""; }
function bnavHas(n, k){ return n.attrs.some(x => x[0] === k); }
// Set an attribute; an empty value removes an optional one. A line is rewritten only when a value really changes.
function bnavSet(n, k, v, optional){
  v = v == null ? "" : String(v);
  const i = n.attrs.findIndex(x => x[0] === k);
  if (i >= 0 && bnavDecode(n.attrs[i][1]) === v && !(optional && v === "")) return false;
  if (i < 0 && optional && v === "") return false;
  if (optional && v === "") n.attrs.splice(i, 1);
  else if (i >= 0) n.attrs[i][1] = bnavEncode(v);
  else n.attrs.push([k, bnavEncode(v)]);
  n.raw = null;
  return true;
}
// A new element under parent, after `after` (or after the last of its tag, or at the end), indented like its siblings.
function bnavAdd(parent, tag, attrs, self, after){
  const like = bnavEls(parent, tag);
  const indent = like.length ? like[0].indent : (parent.indent || "") + "\t";
  const node = { tag, indent, attrs: Object.entries(attrs).map(([k, v]) => [k, bnavEncode(v)]), self, tail: "", raw: null, closeRaw: null, children: [] };
  const ref = after || like[like.length - 1];
  const at = ref ? parent.children.indexOf(ref) + 1 : parent.children.length;
  const blank = tag === "zone" && ref ? [{ text: "" }] : []; // zones.xml keeps a blank line between zones
  parent.children.splice(at, 0, ...blank, node);
  return node;
}
function bnavRemove(parent, node){
  const i = parent.children.indexOf(node);
  if (i < 0) return;
  const next = parent.children[i + 1], prev = parent.children[i - 1];
  if (node.tag === "zone" && next && next.text === "") parent.children.splice(i, 2);
  else if (node.tag === "zone" && prev && prev.text === "") parent.children.splice(i - 1, 2);
  else parent.children.splice(i, 1);
}

// Untrimmed is refused: the server's Integer.parseInt does not trim, and " 123" would fail the whole file.
function bnavInt(v){ return /^-?\d+$/.test(String(v)); }
function bnavSpawns(zone){ return bnavEls(zone, "monster").reduce((s, m) => s + Math.max(1, parseInt(bnavGet(m, "count"), 10) || 1), 0); }
function bnavPoint(n){ return { x: +bnavGet(n, "x"), y: +bnavGet(n, "y"), z: +bnavGet(n, "z") }; }

// The flags the zone review page shows that zones.xml alone can tell, plus what would make the server skip the zone.
function bnavFlags(zone, areasOfGround){
  const flags = [];
  const spots = bnavEls(zone, "spot");
  const spawns = bnavSpawns(zone);
  if (areasOfGround > 1 && spawns < BNAV_THIN) flags.push("thin: " + spawns + " spawns");
  const tp = bnavEls(zone, "teleport")[0];
  if (tp && spots.length){
    const a = bnavPoint(tp), b = bnavPoint(spots[0]);
    const walk = Math.round(Math.hypot(a.x - b.x, a.y - b.y));
    if (walk > BNAV_LONG_WALK) flags.push("long walk: " + walk + " from the landing");
  }
  if (!spots.length) flags.push("no spot: the server skips this zone");
  return flags;
}

// How bots get into a zone, as ZoneChooser.cheapest routes them: a gatekeeper teleport, a dungeon entrance, or on foot from a town on the
// same land (ZoneCatalog.sameLand: the first island box holding the point, else the mainland). Newbie grounds walk from any such town;
// other zones need one within ZoneChooser.WALK_RANGE (planar) and must not be a catacomb or necropolis (only their gatekeeper gets in).
// Returns why there is no way in, or null.
const BNAV_WALK_RANGE = 15000;
function bnavNoWayIn(root, zone){
  const spot = bnavEls(zone, "spot")[0];
  if (!spot || bnavEls(zone, "teleport").length || bnavEls(zone, "entrance").length) return null; // no spot is refused on its own
  const num = (n, k, d) => bnavGet(n, k) === "" ? d : +bnavGet(n, k);
  const islands = bnavEls(root, "island").map(i => ({ minX: +bnavGet(i, "minX"), maxX: +bnavGet(i, "maxX"), minY: +bnavGet(i, "minY"), maxY: +bnavGet(i, "maxY"), minZ: num(i, "minZ", -Infinity), maxZ: num(i, "maxZ", Infinity) }));
  const land = p => islands.find(i => p.x >= i.minX && p.x <= i.maxX && p.y >= i.minY && p.y <= i.maxY && p.z >= i.minZ && p.z <= i.maxZ) || null;
  const c = bnavPoint(spot), mine = land(c), towns = bnavEls(root, "town").map(bnavPoint).filter(t => land(t) === mine);
  if (bnavGet(zone, "starterRace") !== "") return towns.length ? null : "newbie grounds with no town on their land to walk from";
  if (bnavGet(zone, "signs") !== "") return "a catacomb or necropolis needs a teleport or an entrance";
  return towns.some(t => Math.hypot(t.x - c.x, t.y - c.y) <= BNAV_WALK_RANGE) ? null : "no gatekeeper teleport, no dungeon entrance, and no town on its land within " + BNAV_WALK_RANGE + " of its first spot";
}

// Problems that would make the server fail or skip data; empty when the files can be saved.
function bnavValidate(docs){
  const errs = [];
  const names = new Set();
  const pointOk = (n, what) => { for (const k of ["x", "y", "z"]) if (!bnavInt(bnavGet(n, k))) { errs.push(what + ": " + k + " must be a whole number"); return; } };
  if (docs.zones){
    for (const z of bnavEls(bnavRoot(docs.zones), "zone")){
      const name = bnavGet(z, "name"), what = "zone " + (name || "(no name)");
      for (const k of BNAV_ZONE_REQUIRED) if (!bnavGet(z, k).trim()) errs.push(what + ": " + k + " is empty");
      if (names.has(name)) errs.push(what + ": the name is used twice");
      names.add(name);
      for (const k of ["minLevel", "maxLevel", "questMin", "questLast"]) if (bnavGet(z, k) !== "" && !bnavInt(bnavGet(z, k))) errs.push(what + ": " + k + " must be a whole number");
      if (bnavInt(bnavGet(z, "minLevel")) && bnavInt(bnavGet(z, "maxLevel")) && +bnavGet(z, "minLevel") > +bnavGet(z, "maxLevel")) errs.push(what + ": minLevel is above maxLevel");
      if (bnavGet(z, "mobLevel") !== "" && isNaN(+bnavGet(z, "mobLevel"))) errs.push(what + ": mobLevel must be a number");
      if (!bnavEls(z, "spot").length) errs.push(what + ": needs at least one spot (the server skips a zone without)");
      const noWay = bnavNoWayIn(bnavRoot(docs.zones), z);
      if (noWay) errs.push(what + ": bots have no way in (" + noWay + ")");
      bnavEls(z, "spot").forEach(s => pointOk(s, what + " spot"));
      bnavEls(z, "teleport").forEach(t => { pointOk(t, what + " teleport"); if (!bnavInt(bnavGet(t, "fee"))) errs.push(what + " teleport: fee must be a whole number"); });
      bnavEls(z, "monster").forEach(m => { if (!bnavInt(bnavGet(m, "npcId")) || !bnavInt(bnavGet(m, "count"))) errs.push(what + ": monster npcId and count must be whole numbers"); });
    }
  }
  if (docs.walks){
    for (const town of bnavEls(bnavRoot(docs.walks), "town"))
      for (const w of bnavEls(town, "walk")) bnavEls(w, "point").forEach(p => pointOk(p, "walk in " + bnavGet(town, "name")));
  }
  if (docs.places){
    const root = bnavRoot(docs.places);
    for (const g of bnavEls(root, "giver")){
      const what = "quest " + bnavGet(g, "quest") + " giver";
      for (const k of ["quest", "npc", "x", "y"]) if (!bnavInt(bnavGet(g, k))) errs.push(what + ": " + k + " must be a whole number");
    }
    for (const h of bnavEls(root, "hunt")){
      if (docs.zones && !names.has(bnavGet(h, "zone"))) errs.push("quest hunt in \"" + bnavGet(h, "zone") + "\": no zone has that name");
      if (!bnavInt(bnavGet(h, "npc")) || !bnavInt(bnavGet(h, "count"))) errs.push("quest hunt in " + bnavGet(h, "zone") + ": npc and count must be whole numbers");
    }
  }
  return errs;
}

// Rename a zone and the quest hunts that name it. Returns how many hunts followed, or -1 when the name did not change.
function bnavRenameZone(docs, zone, to){
  const from = bnavGet(zone, "name");
  if (from === to) return -1;
  bnavSet(zone, "name", to);
  let hunts = 0;
  if (docs.places) for (const h of bnavEls(bnavRoot(docs.places), "hunt")) if (bnavGet(h, "zone") === from){ bnavSet(h, "zone", to); hunts++; }
  return hunts;
}

// A new area of like's ground named `name`, after `after`: like's levels, starter race, quest window and signs,
// its catacomb entrance and its teleports; no spots or monsters.
function bnavNewArea(root, like, name, after){
  const attrs = { name };
  for (const k of ["minLevel", "maxLevel", "mobLevel", "starterRace", "ground", "questMin", "questLast", "signs"]) if (bnavHas(like, k)) attrs[k] = bnavGet(like, k);
  const z = bnavAdd(root, "zone", attrs, false, after);
  for (const tag of ["entrance", "teleport"]) bnavEls(like, tag).forEach(t => bnavAdd(z, tag, Object.fromEntries(t.attrs.map(([k, v]) => [k, bnavDecode(v)])), true));
  return z;
}

// zone_combat.tsv with the zones renamed ([[old, new], ...]): column 2 of ZONE/REST/ZUNDEAD rows, every other line byte for byte.
function bnavRenameCombat(text, renames){
  const to = new Map(renames);
  return String(text).split("\n").map(line => {
    const c = line.split("\t");
    if (c.length < 2 || !BNAV_COMBAT_ROWS.has(c[0]) || !to.has(c[1])) return line;
    c[1] = to.get(c[1]);
    return c.join("\t");
  }).join("\n");
}
// The zone names zone_combat.tsv has rows for.
function bnavCombatZones(text){
  const out = new Set();
  for (const line of String(text).split("\n")){ const c = line.split("\t"); if (c[0] === "ZONE" && c.length > 1) out.add(c[1]); }
  return out;
}

// "npcId count" lines <-> monster/hunt elements. Returns null when a line is not two whole numbers.
function bnavParsePairs(text){
  const out = [];
  for (const line of String(text).split(/\n/)){
    const t = line.trim();
    if (!t) continue;
    const m = /^(\d+)\s+(\d+)$/.exec(t);
    if (!m) return null;
    out.push([m[1], m[2]]);
  }
  return out;
}

// The zone review in the panel (the generated tools/zone_review page is not shipped): every area of the zone's ground side by side, with
// its levels, spawns, spots, walk-in from the landing, flags and monster mix. data: bnavCombatData (names and levels), or null for ids only.
function bnavReviewHtml(z, sibs, data, esc){
  const rows = sibs.map(a => {
    const tp = bnavEls(a, "teleport")[0], sp = bnavEls(a, "spot")[0];
    const walk = tp && sp ? Math.round(Math.hypot(+bnavGet(tp, "x") - +bnavGet(sp, "x"), +bnavGet(tp, "y") - +bnavGet(sp, "y"))) : "";
    const mons = bnavEls(a, "monster").map(m => [bnavGet(m, "npcId"), +bnavGet(m, "count")]).sort((x, y) => y[1] - x[1]).map(([id, c]) => {
      const n = data && data.npcs.get(+id);
      return esc(n ? n.name + " " + n.level : "#" + id) + " ×" + c;
    }).join(", ");
    const flags = bnavFlags(a, sibs.length).map(f => '<span class="chip" style="border-color:var(--danger)">' + esc(f) + "</span>").join(" ");
    return "<tr" + (a === z ? ' style="font-weight:bold"' : "") + "><td>" + esc(bnavGet(a, "name").split(": ").pop()) + "</td><td>" + esc(bnavGet(a, "minLevel") + "-" + bnavGet(a, "maxLevel")) +
      "</td><td>" + esc(bnavGet(a, "mobLevel")) + "</td><td>" + bnavSpawns(a) + "</td><td>" + bnavEls(a, "spot").length + "</td><td>" + walk + "</td><td>" + mons + (flags ? "<br>" + flags : "") + "</td></tr>";
  }).join("");
  return '<div style="margin-top:6px;overflow-x:auto"><b>' + esc(bnavGet(z, "ground")) + "</b>: " + sibs.length + ' area(s)<table style="font-size:12px;width:100%"><tr><th>area</th><th>levels</th><th>mob lvl</th><th>spawns</th><th>spots</th><th>walk-in</th><th>monsters</th></tr>' + rows + "</table></div>";
}

// ---- the edits file (map_edits.json): what the map changed, for the builders to apply after a rebuild ----
function bnavPairsOf(n){ return n.attrs.map(([k, v]) => [k, bnavDecode(v)]); }
function bnavSnapZone(z){ const kids = {}; for (const t of BNAV_KIDS) kids[t] = bnavEls(z, t).map(bnavPairsOf); return { name: bnavGet(z, "name"), attrs: bnavPairsOf(z), kids }; }
// Each zone's quest hunts as sorted "npc count" pairs (order in the file does not matter to the server).
function bnavHuntsByZone(docs){
  const out = new Map();
  if (docs.places) for (const h of bnavEls(bnavRoot(docs.places), "hunt")){
    const z = bnavGet(h, "zone");
    if (!out.has(z)) out.set(z, []);
    out.get(z).push([bnavGet(h, "npc"), bnavGet(h, "count")]);
  }
  out.forEach(list => list.sort((a, b) => a[0] - b[0] || a[1] - b[1]));
  return out;
}
// The state as loaded, to tell later what the map changed: each zone and giver node, and the hunts.
function bnavSnapshot(docs){
  const nodes = new Map();
  if (docs.zones) bnavEls(bnavRoot(docs.zones), "zone").forEach(z => nodes.set(z, bnavSnapZone(z)));
  if (docs.places) bnavEls(bnavRoot(docs.places), "giver").forEach(g => nodes.set(g, { quest: bnavGet(g, "quest"), attrs: bnavPairsOf(g) }));
  return { nodes, hunts: bnavHuntsByZone(docs) };
}
// The edits file after this session: prev (the file as read, or {}) plus what changed between snap and docs.
function bnavMergeEdits(prev, snap, docs){
  const e = JSON.parse(JSON.stringify(prev || {}));
  e.renames = e.renames || []; e.deleted = e.deleted || []; e.zones = e.zones || {}; e.added = e.added || {}; e.hunts = e.hunts || {}; e.givers = e.givers || {};
  const move = (obj, a, b) => { if (a in obj){ obj[b] = obj[a]; delete obj[a]; } };
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  const huntsNow = bnavHuntsByZone(docs);
  if (docs.zones){
    const list = bnavEls(bnavRoot(docs.zones), "zone"), seen = new Set();
    list.forEach((z, i) => {
      const s = snap.nodes.get(z), cur = bnavSnapZone(z), name = cur.name, after = i ? bnavGet(list[i - 1], "name") : null;
      if (s) seen.add(z);
      if (s && s.name !== name){
        if (s.name in e.added) move(e.added, s.name, name);
        else {
          const r = e.renames.find(x => x[1] === s.name);
          if (r) r[1] = name; else e.renames.push([s.name, name]);
          e.renames = e.renames.filter(x => x[0] !== x[1]);
          move(e.zones, s.name, name);
        }
        move(e.hunts, s.name, name);
      }
      if (!s || name in e.added) e.added[name] = { after, attrs: cur.attrs, kids: cur.kids };
      else {
        const was = Object.fromEntries(s.attrs), now = Object.fromEntries(cur.attrs), ch = e.zones[name] || { attrs: {}, kids: {} };
        for (const k of new Set([...Object.keys(was), ...Object.keys(now)])) if (k !== "name" && was[k] !== now[k]) ch.attrs[k] = k in now ? now[k] : null;
        for (const t of BNAV_KIDS) if (!same(s.kids[t], cur.kids[t])) ch.kids[t] = cur.kids[t];
        if (Object.keys(ch.attrs).length || Object.keys(ch.kids).length) e.zones[name] = ch;
      }
      const had = s ? snap.hunts.get(s.name) || [] : [], has = huntsNow.get(name) || [];
      if (!same(had, has)) e.hunts[name] = has;
    });
    for (const [node, s] of snap.nodes){
      if (node.tag !== "zone" || seen.has(node)) continue;
      if (s.name in e.added) delete e.added[s.name];
      else if (!e.deleted.includes(s.name)) e.deleted.push(s.name);
      delete e.zones[s.name]; delete e.hunts[s.name];
    }
  }
  if (docs.places){
    // Givers are keyed by the quest id the builder gives them (an earlier edit may have changed the quest attribute since).
    const keyOf = quest => Object.keys(e.givers).find(k => e.givers[k] && Object.fromEntries(e.givers[k].attrs).quest === quest) || quest;
    const now = bnavEls(bnavRoot(docs.places), "giver"), seen = new Set(now);
    for (const g of now){
      const s = snap.nodes.get(g), attrs = bnavPairsOf(g);
      if (!s) e.givers[bnavGet(g, "quest")] = { attrs };
      else if (!same(s.attrs, attrs)) e.givers[keyOf(s.quest)] = { attrs };
    }
    for (const [node, s] of snap.nodes) if (node.tag === "giver" && !seen.has(node)) e.givers[keyOf(s.quest)] = null;
  }
  return e;
}

// ---- a new zone's zone_combat.tsv rows, computed as tools/combat_sim/build_zone_monsters.py and build_zone_combat.py --update-zones do:
// spawn-weighted averages of its monsters' datapack stats (with the engine's passive, stat-bonus and level multipliers) and the
// respawn rate of their spawns. No simulation. Python's round() and str() are copied so the row is the builder's, byte for byte.
const BNAV_PASSIVES = { 4408: "maxHp", 4410: "pAtk", 4411: "mAtk", 4412: "pDef", 4413: "mDef", 4414: "pDef", 4415: "pAtk" };
function bnavAttrsOf(tag){ return Object.fromEntries([...tag.matchAll(/([\w:.-]+)="([^"]*)"/g)].map(m => [m[1], m[2]])); }
function bnavFirstTag(block, tag){ const m = new RegExp("<" + tag + "(\\s[^>]*)?>").exec(block); return m ? bnavAttrsOf(m[0]) : null; }
function bnavPyRound(x, n){
  n = n || 0;
  const exact = x.toFixed(Math.min(100, n + 60)), digits = exact.slice(exact.indexOf(".") + 1 + n);
  let r = +x.toFixed(n);
  if (/^50*$/.test(digits)){ const f = 10 ** n, lo = Math.floor(x * f + 1e-9); r = (lo % 2 === 0 ? lo : lo + 1) / f; } // an exact tie goes to even, as Python does
  return r;
}
// Python's sum() of floats (3.12+ adds them with Neumaier compensation, so a plain loop can differ in the last bit).
function bnavPySum(values){
  let total = 0.0, comp = 0.0;
  for (const x of values){ const t = total + x; comp += Math.abs(total) >= Math.abs(x) ? (total - t) + x : (x - t) + total; total = t; }
  return comp && isFinite(comp) ? total + comp : total;
}
function bnavPyStr(v, isInt){ return isInt ? String(v) : (Number.isInteger(v) ? v.toFixed(1) : String(v)); }
// Game data the rows need: statBonus.xml, the passives' skill file, every stats/npcs file and every spawns file (texts).
function bnavCombatData(statBonusText, skillTexts, npcTexts, spawnTexts){
  const sb = {};
  for (const m of statBonusText.matchAll(/<(STR|INT|CON|MEN|DEX|WIT)>([\s\S]*?)<\/\1>/g)){
    const t = {}; for (const x of m[2].matchAll(/<stat value="(\d+)" bonus="([^"]+)"/g)) t[+x[1]] = +x[2];
    const keys = Object.keys(t).map(Number); sb[m[1]] = { t, lo: Math.min(...keys), hi: Math.max(...keys) };
  }
  const bonus = (stat, value) => { const b = sb[stat]; return b.t[Math.max(b.lo, Math.min(parseInt(value, 10), b.hi))]; };
  const tables = {};
  for (const text of skillTexts) for (const m of text.matchAll(/<skill id="(\d+)"[^>]*>([\s\S]*?)<\/skill>/g)){
    const sid = +m[1]; if (!(sid in BNAV_PASSIVES)) continue;
    const tb = {}; for (const t of m[2].matchAll(/<table name="([^"]+)">([^<]*)<\/table>/g)) tb[t[1]] = t[2].trim().split(/\s+/);
    for (const mul of m[2].matchAll(/<mul stat="([^"]+)"[^>]*>([^<]*)<\/mul>/g)) if (mul[1] === BNAV_PASSIVES[sid]) tables[sid] = [mul[2].trim(), tb];
  }
  const passive = (skills, stat) => {
    let out = 1.0;
    for (const [sid, lvl] of skills) if (sid in tables && BNAV_PASSIVES[sid] === stat){
      const [ref, tb] = tables[sid], vals = tb[ref];
      out *= vals && vals.length ? parseFloat(vals[Math.min(lvl, vals.length) - 1]) : parseFloat(ref);
    }
    return out;
  };
  const npcs = new Map();
  for (const text of npcTexts) for (const m of text.matchAll(/<npc\s[^>]*?\/>|<npc\s[^>]*>[\s\S]*?<\/npc>/g)){
    const block = m[0]; if (/^<npc\s[^>]*?\/>$/.test(block)) continue;
    const head = bnavAttrsOf(/<npc\s[^>]*>/.exec(block)[0]), stm = /<stats(\s[^>]*)?>([\s\S]*?)<\/stats>/.exec(block);
    if (!stm) continue;
    const st = bnavAttrsOf("<stats" + (stm[1] || "") + ">"), a = bnavFirstTag(stm[2], "attack"), d = bnavFirstTag(stm[2], "defence"), v = bnavFirstTag(stm[2], "vitals");
    if (!a || !d || !v) continue;
    const skills = [...block.matchAll(/<skill\s[^>]*>/g)].map(x => bnavAttrsOf(x[0])).filter(x => x.id && x.level).map(x => [+x.id, +x.level]);
    const lm = (+head.level + 89) / 100, sbf = nm => bonus(nm, st[nm.toLowerCase()]);
    const shots = bnavFirstTag(block, "shots"), acq = bnavFirstTag(block, "acquire"), ai = bnavFirstTag(block, "ai"), race = /<race>([^<]*)<\/race>/.exec(block);
    const soul = shots ? parseInt(shots.soul || 0, 10) || 0 : 0, chance = shots ? parseInt(shots.shotChance || 0, 10) || 0 : 0;
    npcs.set(+head.id, { name: head.name, level: +head.level, type: head.type,
      hp: parseFloat(v.hp) * passive(skills, "maxHp") * sbf("CON"),
      patk: parseFloat(a.physical) * passive(skills, "pAtk") * sbf("STR") * lm, matk: parseFloat(a.magical) * passive(skills, "mAtk") * sbf("INT") ** 2 * lm ** 2,
      aspd: parseFloat(a.attackSpeed) * sbf("DEX"), crit: parseFloat(a.critical || 0) * sbf("DEX"), shotp: shots && soul > 0 ? Math.min(1.0, (chance + 1) / 100.0) : 0.0,
      acc: parseFloat(a.accuracy || 0), pdef: parseFloat(d.physical) * passive(skills, "pDef") * lm, mdef: parseFloat(d.magical) * passive(skills, "mDef") * sbf("MEN") * lm,
      exp: acq ? parseFloat(acq.exp || 0) : 0, race: race ? race[1].trim().toUpperCase() : "",
      aggro: !!ai && parseFloat(ai.aggroRange || 0) > 0 && ai.isAggressive !== "false" });
  }
  const respawn = new Map();
  for (const text of spawnTexts) for (const m of text.matchAll(/<npc\s[^>]*>/g)){
    const n = bnavAttrsOf(m[0]), delay = parseFloat(n.respawnDelay || 0) || 0;
    if (delay > 0){ const id = +n.id; if (!respawn.has(id)) respawn.set(id, []); respawn.get(id).push([parseInt(n.count || "1", 10), delay]); }
  }
  return { npcs, respawn };
}
// The ZONE row of zone_combat.tsv for a zone element (and its ZUNDEAD row when it has undead), or null when none of its monsters is known.
function bnavZoneRows(zone, data){
  const mons = bnavEls(zone, "monster").map(m => [+bnavGet(m, "npcId"), parseInt(bnavGet(m, "count") || "1", 10)]);
  const known = mons.filter(([i]) => data.npcs.has(i)).map(([i, c]) => [data.npcs.get(i), c]);
  if (!known.length) return null;
  const tw = known.reduce((s, [, c]) => s + c, 0), wm = k => bnavPySum(known.map(([m, c]) => m[k] * c)) / tw;
  let perS = 0.0;
  for (const [i, c] of mons) if (data.respawn.has(i)){
    const list = data.respawn.get(i), w = list.reduce((s, [cc]) => s + cc, 0), delay = bnavPySum(list.map(([cc, dd]) => cc * dd)) / w;
    perS += c / delay;
  }
  const share = f => known.reduce((s, [m, c]) => s + (f(m) ? c : 0), 0);
  const r = (x, n) => bnavPyStr(bnavPyRound(x, n), n === undefined);
  const cols = [bnavGet(zone, "name"), bnavGet(zone, "minLevel"), bnavGet(zone, "maxLevel"), r(wm("level"), 1), r(wm("hp")), r(wm("pdef"), 1), r(wm("mdef"), 1),
    r(wm("patk"), 1), r(wm("matk"), 1), r(perS * 60, 1), String(bnavEls(zone, "spot").length), r(100 * share(m => m.aggro) / tw), r(wm("exp")),
    r(wm("acc"), 1), r(wm("aspd")), r(wm("crit"), 2), r(wm("shotp"), 3)];
  const undead = bnavPyRound(100 * share(m => m.race === "UNDEAD") / tw);
  return { zone: cols[0], minLevel: +cols[1], maxLevel: +cols[2], line: "ZONE\t" + cols.join("\t"), undead: undead > 0 ? "ZUNDEAD\t" + cols[0] + "\t" + (undead / 100).toFixed(3) : null };
}
// zone_combat.tsv with rows added for zones it lacks, where --update-zones puts them: ZONE rows after the last ZONE row, ZUNDEAD rows
// after the last ZUNDEAD row, in the builder's order (levels, then name). Every other line byte for byte.
function bnavAddCombatRows(text, rows){
  const have = bnavCombatZones(text), add = rows.filter(r => r && !have.has(r.zone));
  if (!add.length) return text;
  add.sort((a, b) => a.minLevel - b.minLevel || a.maxLevel - b.maxLevel || (a.zone < b.zone ? -1 : a.zone > b.zone ? 1 : 0));
  const eol = text.indexOf("\r\n") >= 0 ? "\r\n" : "\n", lines = text.split(eol);
  const lastOf = kind => lines.reduce((at, l, i) => l.startsWith(kind + "\t") ? i : at, -1);
  const undead = add.filter(r => r.undead).map(r => r.undead), uAt = lastOf("ZUNDEAD");
  if (uAt >= 0 && undead.length) lines.splice(uAt + 1, 0, ...undead);
  lines.splice(lastOf("ZONE") + 1, 0, ...add.map(r => r.line));
  return lines.join(eol);
}

// ---- heights from the server's geodata: data/geodata/<rx>_<ry>.l2j read as GeoEngine, Region and the Flat/Complex/MultilayerBlock classes
// read it (little-endian; 256x256 blocks of 8x8 cells, 16 world units a cell). ----
const BNAV_GEO_MIN_X = -655360, BNAV_GEO_MIN_Y = -589824;
function bnavGeoXY(x, y){ return [Math.trunc((x - BNAV_GEO_MIN_X) / 16), Math.trunc((y - BNAV_GEO_MIN_Y) / 16)]; }
// The file holding a world point.
function bnavGeoFile(x, y){ const [gx, gy] = bnavGeoXY(x, y); return Math.floor(gx / 2048) + "_" + Math.floor(gy / 2048) + ".l2j"; }
// A region file's block offsets. Refuses what Region.load refuses (an unknown block type, a bad layer count) and a file whose size is
// not its blocks'.
function bnavGeoRegion(buf){
  const b = new Uint8Array(buf), offs = new Int32Array(65536);
  let p = 0;
  for (let i = 0; i < 65536; i++){
    if (p >= b.length) throw new Error("ends before block " + i + " of 65536, not L2J geodata");
    offs[i] = p;
    const type = b[p++];
    if (type === 0) p += 2;
    else if (type === 1) p += 128;
    else if (type === 2){
      for (let c = 0; c < 64; c++){ const n = b[p]; if (p >= b.length || n === 0 || n > 125) throw new Error("bad layer count " + n + " in block " + i + ", not L2J geodata"); p += 1 + 2 * n; }
    } else throw new Error("block type " + type + " in block " + i + ", not L2J geodata");
  }
  if (p !== b.length) throw new Error((p > b.length ? "ends inside the last block" : "has bytes after the last block") + ", not L2J geodata");
  return { b, offs };
}
// GeoEngine.getHeight(x, y, z): the cell's height (one layer) or its layer nearest z; a nearest layer over 1000 above z gives the next lower one.
function bnavGeoHeight(region, x, y, z){
  const [gx, gy] = bnavGeoXY(x, y), b = region.b;
  let p = region.offs[((gx >> 3) % 256) * 256 + ((gy >> 3) % 256)];
  const type = b[p++], s16 = q => ((b[q] | (b[q + 1] << 8)) << 16) >> 16, h = d => (((d & 0xfff0) << 16) >> 16) >> 1, cell = (gx % 8) * 8 + (gy % 8);
  if (type === 0) return s16(p);
  if (type === 1) return h(s16(p + 2 * cell));
  for (let c = 0; c < cell; c++) p += 1 + 2 * b[p];
  let near = null, lower = null;
  for (let k = 0; k < b[p]; k++){
    const lz = h(s16(p + 1 + 2 * k));
    if (lz === z) return lz;
    if (near === null || Math.abs(lz - z) < Math.abs(near - z)) near = lz;
    if (lz < z && (lower === null || lz > lower)) lower = lz;
  }
  return near - z > 1000 ? (lower === null ? z : lower) : near;
}

if (typeof module !== "undefined" && module.exports){
  module.exports = { bnavParse, bnavSerialize, bnavRoot, bnavEls, bnavGet, bnavSet, bnavAdd, bnavRemove, bnavFlags, bnavValidate, bnavNoWayIn, bnavGeoFile, bnavGeoRegion, bnavGeoHeight,
    bnavRenameZone, bnavNewArea, bnavRenameCombat, bnavCombatZones, bnavParsePairs, bnavSpawns, bnavReviewHtml, bnavSnapshot, bnavMergeEdits, bnavCombatData, bnavZoneRows, bnavAddCombatRows, BNAV_FILES, BNAV_EDITS };
}

/* ---------- the map side: mounted by the Population tab (fpcMount) ---------- */
function bnavMount(api){
  const $ = api.$;
  const st = { dir: null, docs: {}, dirty: {}, renames: [], combat: null, snap: null, edits: {}, gameData: null, review: null, sel: null, drag: null, addMode: false, error: "",
    geo: {}, geoDir: undefined, pending: Promise.resolve(), zNote: null, geoWarned: false };
  const shown = () => ({ zones: $("bnavZones").checked, subzones: $("bnavSub").checked, walks: $("bnavWalks").checked, places: $("bnavPlaces").checked });
  const esc = s => String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
  const PALETTE = ["#0072b2", "#d55e00", "#009e73", "#cc79a7", "#e69f00", "#56b4e9", "#8c564b", "#b3a100", "#6a3d9a", "#1b9e77", "#e7298a"];
  const groundColor = g => { let h = 0; for (const c of String(g)) h = (h * 31 + c.charCodeAt(0)) | 0; return PALETTE[Math.abs(h) % PALETTE.length]; };
  const zones = () => st.docs.zones ? bnavEls(bnavRoot(st.docs.zones), "zone") : [];
  const areasOf = ground => zones().filter(z => bnavGet(z, "ground") === ground);

  async function dataDir(){
    const game = api.gameDir();
    if (!game) return null;
    for (const hop of [["modules", "living-population", "data"], ["game", "modules", "living-population", "data"]]){
      try { let d = game; for (const p of hop) d = await d.getDirectoryHandle(p); return d; } catch (_){ /* next */ }
    }
    return null;
  }
  // The game's own data (data/stats, data/spawns), for new zones' cold-combat rows and the zone review's monster names. Read once.
  async function combatData(){
    if (st.gameData) return st.gameData;
    const game = api.gameDir();
    let d = null;
    for (const hop of [["data"], ["game", "data"]]){
      try { let x = game; for (const p of hop) x = await x.getDirectoryHandle(p); d = x; break; } catch (_){ /* next */ }
    }
    if (!d) throw new Error("the game's data folder was not found");
    const text = async (dir, name) => (await (await dir.getFileHandle(name)).getFile()).text();
    const texts = async (dir, deep) => {
      const out = [];
      for await (const h of dir.values()){
        if (h.kind === "directory"){ if (deep) out.push(...await texts(h, true)); }
        else if (h.name.endsWith(".xml")) out.push(await (await h.getFile()).text());
      }
      return out;
    };
    const stats = await d.getDirectoryHandle("stats");
    // shortcut: only the stock skill file that holds the monster passives (4408-4415) is read, not all of stats/skills; read them all if a datapack moves those skills.
    st.gameData = bnavCombatData(await text(stats, "statBonus.xml"), [await text(await stats.getDirectoryHandle("skills"), "04400-04499.xml")],
      await texts(await stats.getDirectoryHandle("npcs"), false), await texts(await d.getDirectoryHandle("spawns"), true));
    return st.gameData;
  }
  // The region file of data/geodata holding (x, y), parsed once (or the Error that says why it can't be read).
  async function geoRegion(x, y){
    const name = bnavGeoFile(x, y);
    if (!(name in st.geo)){
      try {
        if (st.geoDir === undefined){
          st.geoDir = null;
          for (const hop of [["data", "geodata"], ["game", "data", "geodata"]]){
            try { let d = api.gameDir(); for (const q of hop) d = await d.getDirectoryHandle(q); st.geoDir = d; break; } catch (_){ /* next */ }
          }
        }
        if (!st.geoDir) throw new Error("the game's data/geodata folder was not found");
        let fh;
        try { fh = await st.geoDir.getFileHandle(name); }
        catch (err){
          if (err.name !== "NotFoundError") throw err;
          const other = [];
          for await (const h of st.geoDir.values()) if (h.kind === "file" && !h.name.endsWith(".l2j")) other.push(h.name);
          throw new Error(name + " is not in data/geodata" + (other.length ? " (it holds " + other.slice(0, 2).join(", ") + "...: only L2J .l2j geodata is read)" : ""));
        }
        st.geo[name] = bnavGeoRegion(await (await fh.getFile()).arrayBuffer());
      } catch (err){ st.geo[name] = new Error(err.message.startsWith(name) ? err.message : name + ": " + err.message); }
    }
    if (st.geo[name] instanceof Error) throw st.geo[name];
    return st.geo[name];
  }
  // A new or moved point's z from the geodata, the layer nearest refZ (the nearest existing point's z); when the geodata can't be read, refZ
  // itself, with a note. Save waits for these.
  function setHeight(node, refZ, kind){
    const job = (async () => {
      const x = +bnavGet(node, "x"), y = +bnavGet(node, "y");
      let text;
      try { const z = bnavGeoHeight(await geoRegion(x, y), x, y, +refZ); bnavSet(node, "z", z); text = "z " + z + " from the geodata (layer nearest " + refZ + ")"; }
      catch (err){
        bnavSet(node, "z", refZ); text = "z " + refZ + " copied from the nearest point: " + err.message;
        if (!st.geoWarned){ st.geoWarned = true; api.toast("Heights: " + esc(err.message) + ". z is copied from the nearest point; check it by hand.", true); }
      }
      st.zNote = { node, text }; touch(kind); render(); api.draw();
    })();
    st.pending = Promise.all([st.pending, job]);
  }
  // The z of the existing spot, landing or walk point nearest (x, y), or null.
  function nearestZ(x, y){
    let best = null;
    const look = n => { const d = Math.hypot(+bnavGet(n, "x") - x, +bnavGet(n, "y") - y); if (!best || d < best.d) best = { d, z: bnavGet(n, "z") }; };
    zones().forEach(z => { bnavEls(z, "spot").forEach(look); bnavEls(z, "teleport").forEach(look); });
    if (st.docs.walks) bnavEls(bnavRoot(st.docs.walks), "town").forEach(t => bnavEls(t, "walk").forEach(w => bnavEls(w, "point").forEach(look)));
    return best && best.z;
  }
  async function load(){
    st.dir = await dataDir();
    st.geo = {}; st.geoDir = undefined; st.zNote = null; st.geoWarned = false;
    st.docs = {}; st.dirty = {}; st.renames = []; st.combat = null; st.sel = null; st.error = "";
    if (!st.dir){ st.error = "Open the server's game folder in the control panel to edit bot navigation (modules/living-population/data)."; return render(); }
    for (const [kind, file] of Object.entries(BNAV_FILES)){
      try { st.docs[kind] = bnavParse(await (await (await st.dir.getFileHandle(file)).getFile()).text()); }
      catch (err){ st.error += file + ": " + (err.name === "NotFoundError" ? "not found" : err.message) + ". "; }
    }
    try { st.combat = bnavCombatZones(await (await (await st.dir.getFileHandle(BNAV_COMBAT)).getFile()).text()); } catch (_){ /* no cold-combat table: no note */ }
    st.edits = {};
    try { st.edits = JSON.parse(await (await (await st.dir.getFileHandle(BNAV_EDITS)).getFile()).text()); }
    catch (err){ if (err.name !== "NotFoundError") st.error += BNAV_EDITS + ": " + err.message + ". "; }
    st.snap = bnavSnapshot(st.docs);
    render(); api.draw();
    if (window.__bnavPendingZone){ const z = window.__bnavPendingZone; window.__bnavPendingZone = null; jump(z); }
  }
  async function save(){
    await st.pending;
    const errs = bnavValidate(st.docs);
    if (errs.length){ api.toast("Not saved: " + esc(errs.slice(0, 3).join("; ")) + (errs.length > 3 ? " (+" + (errs.length - 3) + " more)" : ""), true); return; }
    const saved = [];
    try {
      // The edits file first: if a later write fails, a rebuild still reproduces what was saved before it.
      const edits = bnavMergeEdits(st.edits, st.snap, st.docs);
      if (JSON.stringify(edits) !== JSON.stringify(st.edits)){
        const w = await (await st.dir.getFileHandle(BNAV_EDITS, { create: true })).createWritable(); await w.write(JSON.stringify(edits, null, 1) + "\n"); await w.close();
        st.edits = edits; saved.push(BNAV_EDITS);
      }
      for (const kind of Object.keys(st.dirty)){
        const text = bnavSerialize(st.docs[kind]);
        const w = await (await st.dir.getFileHandle(BNAV_FILES[kind])).createWritable(); await w.write(text); await w.close();
        st.docs[kind] = bnavParse(text);
        saved.push(BNAV_FILES[kind]);
      }
      if (st.combat){
        // Renamed zones keep their rows; zones the table lacks (added on the map) get rows the way build_zone_combat.py --update-zones makes them.
        const fh = await st.dir.getFileHandle(BNAV_COMBAT), old = await (await fh.getFile()).text();
        let text = st.renames.length ? bnavRenameCombat(old, st.renames) : old;
        const have = bnavCombatZones(text), missing = zones().filter(z => !have.has(bnavGet(z, "name")));
        if (missing.length){
          try { const data = await combatData(); text = bnavAddCombatRows(text, missing.map(z => bnavZoneRows(z, data))); }
          catch (err){ api.toast("zone_combat.tsv: no rows for the new zones (" + esc(err.message) + ")", true); }
        }
        if (text !== old){ const w = await fh.createWritable(); await w.write(text); await w.close(); saved.push(BNAV_COMBAT); }
        st.combat = bnavCombatZones(text);
      }
      if (st.renames.length){
        const fh = await st.dir.getFileHandle(BNAV_RENAMES, { create: true });
        let old = ""; try { old = await (await fh.getFile()).text(); } catch (_){ /* new file */ }
        const eol = old.indexOf("\r\n") >= 0 ? "\r\n" : "\n";
        const add = st.renames.map(r => r[0] + "\t" + r[1]).join(eol) + eol;
        const w = await fh.createWritable(); await w.write(old + (old && !old.endsWith("\n") ? eol : "") + add); await w.close();
        saved.push(BNAV_RENAMES + " (+" + st.renames.length + ")");
      }
    } catch (err){ api.toast("Save failed: " + esc(err.message), true); return; }
    st.dirty = {}; st.renames = []; st.sel = null; st.snap = bnavSnapshot(st.docs);
    render(); api.draw();
    api.toast(saved.length ? "✓ Saved " + saved.join(" · ") + ". Restart the server to apply." : "Nothing changed.");
  }
  function touch(kind){ st.dirty[kind] = true; $("bnavSave").disabled = false; }

  // ---- drawing ----
  function hull(pts){
    if (pts.length < 3) return pts;
    const p = pts.slice().sort((a, b) => a[0] - b[0] || a[1] - b[1]);
    const cross = (o, a, b) => (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    const lo = [], up = [];
    for (const q of p){ while (lo.length >= 2 && cross(lo[lo.length - 2], lo[lo.length - 1], q) <= 0) lo.pop(); lo.push(q); }
    for (const q of p.slice().reverse()){ while (up.length >= 2 && cross(up[up.length - 2], up[up.length - 1], q) <= 0) up.pop(); up.push(q); }
    return lo.slice(0, -1).concat(up.slice(0, -1));
  }
  function screenPts(nodes){ return nodes.map(n => api.w2s(+bnavGet(n, "x"), +bnavGet(n, "y"))); }
  function outline(ctx, pts, col, fill, dash, width){
    if (!pts.length) return;
    const h = hull(pts);
    ctx.setLineDash(dash || []);
    ctx.beginPath();
    if (h.length === 1){ ctx.arc(h[0][0], h[0][1], 10, 0, 7); }
    else { h.forEach((q, k) => k ? ctx.lineTo(q[0], q[1]) : ctx.moveTo(q[0], q[1])); ctx.closePath(); }
    if (fill){ ctx.fillStyle = col + fill; ctx.fill(); }
    ctx.strokeStyle = col; ctx.lineWidth = width || 1.5; ctx.stroke(); ctx.setLineDash([]);
  }
  function onScreen(pts, w, h){ return pts.some(q => q[0] > -50 && q[1] > -50 && q[0] < w + 50 && q[1] < h + 50); }
  function dot(ctx, x, y, r, col, square){
    ctx.beginPath(); if (square) ctx.rect(x - r, y - r, 2 * r, 2 * r); else ctx.arc(x, y, r, 0, 7);
    ctx.fillStyle = col; ctx.fill(); ctx.strokeStyle = "#15161a"; ctx.lineWidth = 1; ctx.stroke();
  }
  function label(ctx, text, x, y, col){ ctx.font = "11px sans-serif"; ctx.lineWidth = 3; ctx.strokeStyle = "#15161a"; ctx.strokeText(text, x, y); ctx.fillStyle = col; ctx.fillText(text, x, y); }
  function draw(ctx, w, h){
    const on = shown(), zoomed = api.scale() > 0.004, sel = st.sel;
    if (on.subzones && st.docs.zones){
      const grounds = new Map();
      zones().forEach(z => { const g = bnavGet(z, "ground"); if (!grounds.has(g)) grounds.set(g, []); grounds.get(g).push(...bnavEls(z, "spot")); });
      grounds.forEach((spots, g) => {
        const pts = screenPts(spots);
        if (!onScreen(pts, w, h)) return;
        const mine = sel && sel.kind === "zone" && bnavGet(sel.node, "ground") === g;
        outline(ctx, pts, groundColor(g), mine ? "18" : "", [6, 4], mine ? 2.5 : 1.2);
        if (zoomed || mine){ const t = hull(pts)[0]; label(ctx, g, t[0] + 4, t[1] - 6, groundColor(g)); }
      });
    }
    if (on.zones && st.docs.zones){
      zones().forEach(z => {
        const spots = bnavEls(z, "spot"), pts = screenPts(spots);
        const isSel = sel && sel.node === z;
        if (!isSel && !onScreen(pts, w, h)) return;
        const col = groundColor(bnavGet(z, "ground"));
        outline(ctx, pts, col, "22", null, isSel ? 3 : 1.2);
        pts.forEach((q, k) => dot(ctx, q[0], q[1], isSel ? (sel.sub === spots[k] ? 6 : 4.5) : 3, isSel && sel.sub === spots[k] ? "#fff" : col));
        if (isSel) bnavEls(z, "teleport").forEach(t => {
          const [tx, ty] = api.w2s(+bnavGet(t, "x"), +bnavGet(t, "y"));
          if (pts.length){ ctx.setLineDash([5, 4]); ctx.beginPath(); ctx.moveTo(tx, ty); ctx.lineTo(pts[0][0], pts[0][1]); ctx.strokeStyle = col; ctx.lineWidth = 1.5; ctx.stroke(); ctx.setLineDash([]); }
          ctx.beginPath(); ctx.moveTo(tx, ty - 9); ctx.lineTo(tx - 8, ty + 6); ctx.lineTo(tx + 8, ty + 6); ctx.closePath();
          ctx.fillStyle = sel.sub === t ? "#fff" : "#111"; ctx.fill(); ctx.strokeStyle = "#fff"; ctx.stroke();
          label(ctx, "landing (" + bnavGet(t, "town") + ")", tx + 10, ty + 4, "#ddd");
        });
        if ((zoomed || isSel) && pts.length){ const c = pts.reduce((a, q) => [a[0] + q[0] / pts.length, a[1] + q[1] / pts.length], [0, 0]); label(ctx, bnavGet(z, "name"), c[0] + 6, c[1] - 6, isSel ? "#fff" : col); }
      });
    }
    if (on.walks && st.docs.walks){
      bnavEls(bnavRoot(st.docs.walks), "town").forEach(town => bnavEls(town, "walk").forEach(wk => {
        const pts = screenPts(bnavEls(wk, "point"));
        const isSel = sel && sel.node === wk;
        if (!isSel && !onScreen(pts, w, h)) return;
        const col = isSel ? "#ffcc44" : "#39c5bb";
        ctx.beginPath(); pts.forEach((q, k) => k ? ctx.lineTo(q[0], q[1]) : ctx.moveTo(q[0], q[1])); ctx.strokeStyle = col; ctx.lineWidth = isSel ? 3 : 1.5; ctx.stroke();
        bnavEls(wk, "point").forEach((p, k) => dot(ctx, pts[k][0], pts[k][1], isSel ? (sel.sub === p ? 6 : 4) : 2.5, isSel && sel.sub === p ? "#fff" : col));
        if (isSel && pts.length) label(ctx, bnavGet(town, "name") + " walk to " + (bnavGet(wk, "npcs") || "?"), pts[pts.length - 1][0] + 8, pts[pts.length - 1][1], col);
      }));
    }
    if (on.places && st.docs.places){
      bnavEls(bnavRoot(st.docs.places), "giver").forEach(g => {
        const [x, y] = api.w2s(+bnavGet(g, "x"), +bnavGet(g, "y"));
        const isSel = sel && sel.node === g;
        if (!isSel && (x < -20 || y < -20 || x > w + 20 || y > h + 20)) return;
        dot(ctx, x, y, isSel ? 6 : 4, isSel ? "#fff" : "#ff7a45", true);
        if (zoomed || isSel) label(ctx, "Q" + bnavGet(g, "quest"), x + 8, y + 4, "#ff7a45");
      });
    }
  }

  // ---- picking and dragging ----
  // Every draggable point of the visible layers, the selected item's first.
  function handles(){
    const on = shown(), out = [];
    const push = (kind, node, parent, sub) => out.push({ kind, node, parent, sub });
    if (st.sel){
      const s = st.sel;
      if (s.kind === "zone"){ bnavEls(s.node, "spot").forEach(p => push("zone", s.node, null, p)); bnavEls(s.node, "teleport").forEach(p => push("zone", s.node, null, p)); }
      if (s.kind === "walk") bnavEls(s.node, "point").forEach(p => push("walk", s.node, s.parent, p));
      if (s.kind === "giver") push("giver", s.node, null, s.node);
    }
    if (on.zones) zones().forEach(z => bnavEls(z, "spot").forEach(p => push("zone", z, null, p)));
    if (on.walks && st.docs.walks) bnavEls(bnavRoot(st.docs.walks), "town").forEach(t => bnavEls(t, "walk").forEach(wk => bnavEls(wk, "point").forEach(p => push("walk", wk, t, p))));
    if (on.places && st.docs.places) bnavEls(bnavRoot(st.docs.places), "giver").forEach(g => push("giver", g, null, g));
    return out;
  }
  function select(sel){ st.sel = sel; st.addMode = false; if (st.review && (!sel || st.review.node !== sel.node)) st.review = null; render(); api.draw(); }
  async function showReview(z){
    if (st.review && st.review.node === z){ st.review = null; render(); return; }
    let data = null;
    try { data = await combatData(); } catch (_){ /* ids only */ }
    st.review = { node: z, html: bnavReviewHtml(z, areasOf(bnavGet(z, "ground")), data, esc) };
    if (st.sel && st.sel.node === z) render();
  }
  function mousedown(mx, my, wx, wy){
    if (st.addMode && st.sel){
      const s = st.sel, tag = s.kind === "zone" ? "spot" : "point", list = bnavEls(s.node, tag);
      const near = list.reduce((b, p) => { const d = Math.hypot(+bnavGet(p, "x") - wx, +bnavGet(p, "y") - wy); return !b || d < b.d ? { p, d } : b; }, null);
      const z = near ? bnavGet(near.p, "z") : (bnavEls(s.node, "teleport")[0] ? bnavGet(bnavEls(s.node, "teleport")[0], "z") : "0");
      s.sub = bnavAdd(s.node, tag, { x: Math.round(wx), y: Math.round(wy), z }, true, s.kind === "walk" && s.sub && s.sub.tag === "point" ? s.sub : null);
      touch(s.kind === "zone" ? "zones" : "walks"); render(); api.draw();
      setHeight(s.sub, z, s.kind === "zone" ? "zones" : "walks");
      return true;
    }
    for (const h of handles()){
      const [sx, sy] = api.w2s(+bnavGet(h.sub, "x"), +bnavGet(h.sub, "y"));
      if (Math.hypot(mx - sx, my - sy) < 7){
        if (!st.sel || st.sel.node !== h.node) select({ kind: h.kind, node: h.node, parent: h.parent, sub: h.sub });
        else { st.sel.sub = h.sub; render(); api.draw(); }
        st.drag = h;
        return true;
      }
    }
    if (shown().zones){
      for (const z of zones()){
        const h = hull(screenPts(bnavEls(z, "spot")));
        if (h.length > 2 && api.inPoly(mx, my, h.map(q => ({ x: q[0], y: q[1] })))){ select({ kind: "zone", node: z, sub: null }); return true; }
      }
    }
    return false;
  }
  function dragTo(wx, wy){
    if (!st.drag) return;
    bnavSet(st.drag.sub, "x", Math.round(wx)); bnavSet(st.drag.sub, "y", Math.round(wy)); st.drag.moved = true;
    touch(st.drag.kind === "zone" ? "zones" : st.drag.kind === "walk" ? "walks" : "places");
    api.draw();
  }
  function dragEnd(){
    if (!st.drag) return;
    const d = st.drag; st.drag = null; render();
    if (d.moved && d.kind !== "giver") setHeight(d.sub, bnavGet(d.sub, "z"), d.kind === "zone" ? "zones" : "walks"); // its own z is the nearest point's
  }

  // ---- the side form ----
  function input(id, label, value, wide){ return '<div' + (wide ? ' style="flex:2"' : "") + '><label>' + esc(label) + '</label><input data-bnav="' + esc(id) + '" value="' + esc(value) + '" /></div>'; }
  function pointRow(n, what){ return '<div class="row">' + ["x", "y", "z"].map(k => input("p:" + k, what + " " + k, bnavGet(n, k))).join("") + "</div>" +
    (st.zNote && st.zNote.node === n ? '<div class="muted">' + esc(st.zNote.text) + "</div>" : ""); }
  function pairs(nodes, a, b){ return nodes.map(n => bnavGet(n, a) + " " + bnavGet(n, b)).join("\n"); }
  function render(){
    const box = $("bnavForm");
    $("bnavStatus").textContent = st.error || (st.docs.zones ? zones().length + " zones, " +
      (st.docs.walks ? bnavEls(bnavRoot(st.docs.walks), "town").reduce((s, t) => s + bnavEls(t, "walk").length, 0) : 0) + " town walks, " +
      (st.docs.places ? bnavEls(bnavRoot(st.docs.places), "giver").length : 0) + " quest givers" : "");
    $("bnavSave").disabled = !Object.keys(st.dirty).length && !st.renames.length;
    const s = st.sel;
    if (!s){ box.innerHTML = '<div class="muted">Click a zone, a spot, a walk point or a quest giver on the map.</div>'; return; }
    let html = "";
    if (s.kind === "zone"){
      const z = s.node, ground = bnavGet(z, "ground"), sibs = areasOf(ground);
      const flags = bnavFlags(z, sibs.length);
      html += "<b>" + esc(bnavGet(z, "name")) + "</b> <span class=\"muted\">" + bnavSpawns(z) + " spawns, " + bnavEls(z, "spot").length + " spots</span>";
      if (st.combat && !st.combat.has(bnavGet(z, "name"))) html += '<div class="muted">No row in zone_combat.tsv yet: Save adds it from the zone\'s monsters (as tools/combat_sim/build_zone_combat.py --update-zones does); a zone with no known monster keeps the flat model.</div>';
      if (flags.length) html += '<div>' + flags.map(f => '<span class="chip" style="border-color:var(--danger)">' + esc(f) + "</span>").join(" ") + "</div>";
      html += '<div class="row">' + input("a:name", "name", bnavGet(z, "name"), true) + input("a:ground", "ground", ground, true) + "</div>";
      html += '<div class="row">' + ["minLevel", "maxLevel", "mobLevel"].map(k => input("a:" + k, k, bnavGet(z, k))).join("") + "</div>";
      html += '<div class="row">' + ["questMin", "questLast", "starterRace", "signs"].map(k => input("a:" + k, k, bnavGet(z, k))).join("") + "</div>";
      html += input("a:description", "description", bnavGet(z, "description"));
      bnavEls(z, "teleport").forEach((t, k) => {
        html += '<div class="muted" style="margin-top:6px">Entry ' + (k + 1) + ": " + esc(bnavGet(t, "town")) + " gatekeeper, " + esc(bnavGet(t, "fee")) + " adena (drag the triangle to move the landing)</div>";
      });
      if (s.sub) html += pointRow(s.sub, s.sub.tag === "teleport" ? "landing" : "spot");
      html += '<div class="row" style="margin-top:6px"><button class="sec" data-act="add">' + (st.addMode ? "Finish adding (Esc)" : "+ Spot (click the map)") + '</button><button class="sec" data-act="delsub"' + (s.sub && s.sub.tag === "spot" ? "" : " disabled") + ">Delete spot</button></div>";
      html += '<label>monsters (npcId count, one per line)</label><textarea data-bnav="monsters" rows="4" style="width:100%">' + esc(pairs(bnavEls(z, "monster"), "npcId", "count")) + "</textarea>";
      if (st.docs.places) html += '<label>quest hunts here (quest_places.xml: npc count)</label><textarea data-bnav="hunts" rows="2" style="width:100%">' + esc(pairs(bnavEls(bnavRoot(st.docs.places), "hunt").filter(h => bnavGet(h, "zone") === bnavGet(z, "name")), "npc", "count")) + "</textarea>";
      if (sibs.length > 1) html += '<div class="muted" style="margin-top:6px">Areas of ' + esc(ground) + ": " + sibs.map((a, i) => a === z ? "<b>" + (i + 1) + "</b>" : '<a href="#" data-area="' + i + '">' + esc(bnavGet(a, "name").split(": ").pop()) + "</a>").join(" · ") + "</div>";
      if (st.review && st.review.node === z) html += st.review.html;
      html += '<div class="row" style="margin-top:6px"><button class="sec" data-act="review">' + (st.review && st.review.node === z ? "Hide zone review" : "Zone review") + '</button><button class="sec" data-act="newarea">+ Area of this ground</button><button data-act="delete">Delete zone</button></div>';
    } else if (s.kind === "walk"){
      html += "<b>" + esc(bnavGet(s.parent, "name")) + " walk</b> <span class=\"muted\">" + bnavEls(s.node, "point").length + " points</span>";
      html += input("a:npcs", "npcs (the walk leads to these NPC ids)", bnavGet(s.node, "npcs"));
      if (s.sub) html += pointRow(s.sub, "point");
      html += '<div class="row" style="margin-top:6px"><button class="sec" data-act="add">' + (st.addMode ? "Finish adding (Esc)" : "+ Point after selected (click the map)") + '</button><button class="sec" data-act="delsub"' + (s.sub ? "" : " disabled") + ">Delete point</button></div>";
      html += '<div class="row" style="margin-top:6px"><button data-act="delete">Delete walk</button></div>';
    } else {
      html += "<b>Quest " + esc(bnavGet(s.node, "quest")) + " giver</b>";
      html += '<div class="row">' + ["quest", "town", "npc"].map(k => input("a:" + k, k, bnavGet(s.node, k))).join("") + "</div>";
      html += '<div class="row">' + ["x", "y"].map(k => input("a:" + k, k, bnavGet(s.node, k))).join("") + "</div>";
      html += '<div class="muted">The server reads the quest and the town; x and y place the NPC on this map.</div>';
      html += '<div class="row" style="margin-top:6px"><button data-act="delete">Delete giver</button></div>';
    }
    box.innerHTML = html;
  }
  function applyField(key, value){
    const s = st.sel;
    if (!s) return;
    const kind = s.kind === "zone" ? "zones" : s.kind === "walk" ? "walks" : "places";
    if (key === "monsters" || key === "hunts"){
      const list = bnavParsePairs(value);
      if (!list){ api.toast("Each line needs two whole numbers: npcId count", true); return; }
      const parent = key === "monsters" ? s.node : bnavRoot(st.docs.places), tag = key === "monsters" ? "monster" : "hunt";
      const a = key === "monsters" ? "npcId" : "npc", zname = bnavGet(s.node, "name");
      const old = bnavEls(parent, tag).filter(n => key === "monsters" || bnavGet(n, "zone") === zname);
      const keep = new Set();
      let last = old[old.length - 1] || null;
      list.forEach(([id, count]) => {
        let n = old.find(o => bnavGet(o, a) === id && !keep.has(o));
        if (!n){ n = bnavAdd(parent, tag, key === "monsters" ? { npcId: id, count } : { zone: zname, npc: id, count }, true, last); last = n; }
        bnavSet(n, "count", count); keep.add(n);
      });
      old.filter(o => !keep.has(o)).forEach(o => bnavRemove(parent, o));
      touch(key === "monsters" ? "zones" : "places"); render(); api.draw(); return;
    }
    const [scope, name] = key.split(":");
    const node = scope === "p" ? s.sub : s.node;
    if (scope === "a" && s.kind === "zone" && name === "name"){
      const from = bnavGet(node, "name");
      if (zones().some(z => z !== node && bnavGet(z, "name") === value)){ api.toast("Another zone already has that name", true); render(); return; }
      const hunts = bnavRenameZone(st.docs, node, value);
      if (hunts >= 0){
        const r = st.renames.find(x => x[1] === from);
        if (r) r[1] = value; else st.renames.push([from, value]);
        st.renames = st.renames.filter(x => x[0] !== x[1]);
        if (hunts > 0) touch("places");
        if (st.combat && st.combat.delete(from)) st.combat.add(value);
      }
    } else bnavSet(node, name, value, s.kind === "zone" && !BNAV_ZONE_REQUIRED.includes(name) && scope === "a");
    touch(kind); render(); api.draw();
    if (scope === "p" && (name === "x" || name === "y") && s.kind !== "giver" && bnavInt(value)) setHeight(node, bnavGet(node, "z"), kind);
  }
  function act(what){
    const s = st.sel;
    if (!s) return;
    const kind = s.kind === "zone" ? "zones" : s.kind === "walk" ? "walks" : "places";
    if (what === "add"){ st.addMode = !st.addMode; render(); return; }
    if (what === "delsub" && s.sub){
      bnavRemove(s.node, s.sub); s.sub = null;
    } else if (what === "delete"){
      if (!confirm("Delete this entry? It is gone from the file when you save.")) return;
      if (s.kind === "zone"){
        const root = bnavRoot(st.docs.zones), name = bnavGet(s.node, "name");
        bnavRemove(root, s.node);
        st.renames = st.renames.filter(r => r[1] !== name);
        if (st.docs.places){
          const pr = bnavRoot(st.docs.places), gone = bnavEls(pr, "hunt").filter(h => bnavGet(h, "zone") === name);
          gone.forEach(h => bnavRemove(pr, h));
          if (gone.length) touch("places");
        }
      } else if (s.kind === "walk") bnavRemove(s.parent, s.node);
      else bnavRemove(bnavRoot(st.docs.places), s.node);
      st.sel = null;
    } else if (what === "review"){ showReview(s.node); return;
    } else if (what === "newarea"){ addZone(s.node); return; }
    touch(kind); render(); api.draw();
  }
  function center(){ const [x, y] = api.center(); return { x: Math.round(x), y: Math.round(y) }; }
  function nearestTown(c){
    const towns = st.docs.zones ? bnavEls(bnavRoot(st.docs.zones), "town") : [];
    return towns.reduce((b, t) => { const d = Math.hypot(+bnavGet(t, "x") - c.x, +bnavGet(t, "y") - c.y); return !b || d < b.d ? { t, d } : b; }, null);
  }
  function addZone(like){
    if (!st.docs.zones) return;
    const c = center(), root = bnavRoot(st.docs.zones);
    const ground = like ? bnavGet(like, "ground") : "New ground";
    let n = 1; while (zones().some(z => bnavGet(z, "name") === ground + ": New area " + n)) n++;
    const z = like ? bnavNewArea(root, like, ground + ": New area " + n, areasOf(ground).pop())
      : bnavAdd(root, "zone", { name: ground + ": New area " + n, minLevel: 1, maxLevel: 10, mobLevel: "5.0", ground }, false, null);
    const zNear = like && bnavEls(like, "spot")[0] ? bnavGet(bnavEls(like, "spot")[0], "z") : nearestZ(c.x, c.y) || "0";
    const spot = bnavAdd(z, "spot", { x: c.x, y: c.y, z: zNear }, true);
    touch("zones"); $("bnavZones").checked = true;
    select({ kind: "zone", node: z, sub: spot });
    setHeight(spot, zNear, "zones");
  }
  function addWalk(){
    if (!st.docs.walks) return;
    const c = center(), near = nearestTown(c);
    if (!near){ api.toast("zones.xml lists no towns", true); return; }
    const name = bnavGet(near.t, "name"), root = bnavRoot(st.docs.walks);
    const town = bnavEls(root, "town").find(t => bnavGet(t, "name") === name) || bnavAdd(root, "town", { name }, false);
    const wk = bnavAdd(town, "walk", { npcs: "" }, false);
    const p = bnavAdd(wk, "point", { x: c.x, y: c.y, z: bnavGet(near.t, "z") }, true);
    touch("walks"); $("bnavWalks").checked = true;
    select({ kind: "walk", node: wk, parent: town, sub: p }); st.addMode = true; render();
    setHeight(p, bnavGet(near.t, "z"), "walks");
  }
  function addGiver(){
    if (!st.docs.places) return;
    const c = center(), near = nearestTown(c);
    const g = bnavAdd(bnavRoot(st.docs.places), "giver", { quest: 0, town: near ? bnavGet(near.t, "name") : "", npc: 0, x: c.x, y: c.y }, true);
    touch("places"); $("bnavPlaces").checked = true;
    select({ kind: "giver", node: g, sub: g });
  }
  function jump(name){
    const z = zones().find(x => bnavGet(x, "name") === name);
    if (!z){ if (st.docs.zones) api.toast("No zone named " + esc(name), true); else window.__bnavPendingZone = name; return; }
    $("bnavZones").checked = true;
    const spots = bnavEls(z, "spot").map(bnavPoint);
    if (spots.length) api.panTo(spots.reduce((s, p) => s + p.x, 0) / spots.length, spots.reduce((s, p) => s + p.y, 0) / spots.length);
    select({ kind: "zone", node: z, sub: null });
  }

  $("bnavForm").addEventListener("change", e => { const k = e.target.dataset && e.target.dataset.bnav; if (k) applyField(k, e.target.value.trim()); });
  $("bnavForm").addEventListener("click", e => {
    const t = e.target;
    if (t.dataset.act){ act(t.dataset.act); }
    else if (t.dataset.area){ e.preventDefault(); const z = areasOf(bnavGet(st.sel.node, "ground"))[+t.dataset.area]; if (z) jump(bnavGet(z, "name")); }
  });
  ["bnavZones", "bnavSub", "bnavWalks", "bnavPlaces"].forEach(id => $(id).addEventListener("change", () => api.draw()));
  $("bnavSave").onclick = save;
  $("bnavReload").onclick = () => { if (!(Object.keys(st.dirty).length || st.renames.length) || confirm("Drop the unsaved bot navigation edits?")) load(); };
  $("bnavNewZone").onclick = () => addZone(null);
  $("bnavNewWalk").onclick = addWalk;
  $("bnavNewGiver").onclick = addGiver;
  window.addEventListener("keydown", e => { if (e.key === "Escape" && st.addMode){ st.addMode = false; render(); } });
  window.__bnavJump = jump;
  return { load, draw, mousedown, dragTo, dragEnd, loaded: () => !!st.dir };
}
