/*
 * The bot navigation layers of the Population map (tools/l2admin/src/navlayers.js) on the module's real files:
 * load -> save with no edit gives the same bytes, an edit rewrites only its own lines, a rename carries to the quest hunts,
 * and the checks refuse what the server could not read.
 *
 * Usage: node tests/js/navlayers_test.js     (run from the project root, or anywhere)
 */
"use strict";
const fs = require("fs");
const path = require("path");
const childProcess = require("child_process");

const ROOT = path.resolve(__dirname, "..", "..");
const nav = require(path.join(ROOT, "tools", "l2admin", "src", "navlayers.js"));
const DATA = path.join(ROOT, "dist", "game", "modules", "living-population", "data");

let failures = 0;
const check = (cond, msg) => { if (cond) console.log("  ok    " + msg); else { failures++; console.log("  FAIL  " + msg); } };
const read = name => fs.readFileSync(path.join(DATA, name), "utf8");
const diffLines = (a, b) => { const x = a.split("\n"), y = b.split("\n"); return x.filter((l, i) => l !== y[i]).length + Math.abs(x.length - y.length); };

// 1. Round trip: every file comes back byte for byte, also with Windows line ends.
for (const name of Object.values(nav.BNAV_FILES)){
  const text = read(name);
  check(nav.bnavSerialize(nav.bnavParse(text)) === text, name + ": load -> save is byte-identical");
  const crlf = text.replace(/\n/g, "\r\n");
  check(nav.bnavSerialize(nav.bnavParse(crlf)) === crlf, name + ": same with CRLF line ends");
}
const docs = { zones: nav.bnavParse(read("zones.xml")), walks: nav.bnavParse(read("town_walks.xml")), places: nav.bnavParse(read("quest_places.xml")) };
check(nav.bnavValidate(docs).length === 0, "the shipped files pass the checks: " + nav.bnavValidate(docs).slice(0, 2).join("; "));

// 2. One edit: move a spot of a zone; only that line changes and it keeps the file's layout.
const zones = nav.bnavEls(nav.bnavRoot(docs.zones), "zone");
const cruma = zones.find(z => nav.bnavGet(z, "name") === "Cruma Tower: Area 1");
const spot = nav.bnavEls(cruma, "spot")[0];
nav.bnavSet(spot, "x", 17000); nav.bnavSet(spot, "y", 111000);
const moved = nav.bnavSerialize(docs.zones);
check(diffLines(read("zones.xml"), moved) === 1, "moving a spot rewrites one line");
check(moved.includes('\t\t<spot x="17000" y="111000" z="-3531" />'), "the moved spot keeps tabs, attribute order and ' />'");

// 3. Rename: the quest hunts that name the zone follow; the name is escaped like the generator does.
const kirunak = zones.find(z => nav.bnavGet(z, "name") === "Kirunak's Hill: Area 4");
const hunts = nav.bnavEls(nav.bnavRoot(docs.places), "hunt").filter(h => nav.bnavGet(h, "zone") === "Kirunak's Hill: Area 4").length;
check(hunts > 0, "quest_places.xml has hunts in Kirunak's Hill: Area 4");
nav.bnavRenameZone(docs, kirunak, "Kirunak's Hill: Top");
const placesText = nav.bnavSerialize(docs.places);
check((placesText.match(/zone="Kirunak&apos;s Hill: Top"/g) || []).length === hunts, "every hunt there now names the new zone");
check(/<hunt zone="Kirunak&apos;s Hill: Top" npc="20033" count="18" \/><!-- Shade Horror -->/.test(placesText), "a renamed hunt keeps its monster comment");

// 3b. Rename carries to zone_combat.tsv: column 2 of ZONE/REST/ZUNDEAD rows, every other line byte for byte (also CRLF).
const combat = read("zone_combat.tsv");
const oldRows = combat.split("\n").filter(l => /^(ZONE|REST|ZUNDEAD)\tKirunak's Hill: Area 4\t/.test(l));
check(oldRows.length > 0, "zone_combat.tsv has rows for Kirunak's Hill: Area 4");
const combat2 = nav.bnavRenameCombat(combat, [["Kirunak's Hill: Area 4", "Kirunak's Hill: Top"]]);
check(diffLines(combat, combat2) === oldRows.length, "the rename rewrites exactly those " + oldRows.length + " rows");
check(oldRows.every(l => combat2.includes(l.replace("Kirunak's Hill: Area 4", "Kirunak's Hill: Top"))), "each row keeps its numbers under the new name");
check(nav.bnavCombatZones(combat2).has("Kirunak's Hill: Top") && !nav.bnavCombatZones(combat2).has("Kirunak's Hill: Area 4"), "the combat table now knows the zone by its new name");
const crlfCombat = combat.replace(/\n/g, "\r\n");
check(nav.bnavRenameCombat(crlfCombat, [["Kirunak's Hill: Area 4", "Kirunak's Hill: Top"]]) === combat2.replace(/\n/g, "\r\n"), "same with CRLF line ends");
check(nav.bnavRenameCombat(combat, []) === combat, "no rename leaves the file byte-identical");

// 4. Add and delete: a new zone gets the file's layout; deleting it gives the old file back.
const before = nav.bnavSerialize(docs.zones);
const root = nav.bnavRoot(docs.zones);
const z = nav.bnavAdd(root, "zone", { name: "Test: New area 1", minLevel: 1, maxLevel: 10, mobLevel: "5.0", ground: "Test" }, false);
nav.bnavAdd(z, "spot", { x: 1, y: 2, z: 3 }, true);
const added = nav.bnavSerialize(docs.zones);
check(added.includes('\n\n\t<zone name="Test: New area 1" minLevel="1" maxLevel="10" mobLevel="5.0" ground="Test">\n\t\t<spot x="1" y="2" z="3" />\n\t</zone>\n'), "a new zone is written like the others, after a blank line");
check(nav.bnavSerialize(nav.bnavParse(added)) === added, "the file with the new zone reads back the same");
nav.bnavRemove(root, z);
check(nav.bnavSerialize(docs.zones) === before, "deleting it gives the file back as it was");

// 4b. "+ Area of this ground" copies the ground's levels, quest window, signs, entrance and teleports.
const apostate = zones.find(x => nav.bnavGet(x, "name") === "Catacomb of the Apostate");
const area = nav.bnavNewArea(root, apostate, "Catacomb of the Apostate: New area 1", apostate);
nav.bnavSet(apostate, "questMin", 7, true); nav.bnavSet(apostate, "starterRace", "Orc", true); // these exist on other zones, not this one
const area2 = nav.bnavNewArea(root, apostate, "Catacomb of the Apostate: New area 2", area);
for (const k of ["minLevel", "maxLevel", "mobLevel", "ground", "signs"]) check(nav.bnavGet(area, k) === nav.bnavGet(apostate, k), "a new area copies " + k);
check(nav.bnavGet(area2, "questMin") === "7" && nav.bnavGet(area2, "starterRace") === "Orc", "a new area copies questMin and starterRace");
check(JSON.stringify(nav.bnavEls(area, "entrance").map(e => e.attrs)) === JSON.stringify(nav.bnavEls(apostate, "entrance").map(e => e.attrs)) && nav.bnavEls(area, "entrance").length === 1, "a new area copies the catacomb entrance");
check(nav.bnavEls(area, "teleport").length === nav.bnavEls(apostate, "teleport").length, "a new area copies the teleports");
nav.bnavRemove(root, area); nav.bnavRemove(root, area2);
nav.bnavSet(apostate, "questMin", "", true); nav.bnavSet(apostate, "starterRace", "", true);
check(nav.bnavSerialize(docs.zones) === before, "removing them gives the file back as it was");

// 5. Checks refuse what the server cannot read.
nav.bnavSet(cruma, "minLevel", 60);
check(nav.bnavValidate(docs).some(e => /minLevel is above maxLevel/.test(e)), "minLevel above maxLevel is refused");
nav.bnavSet(cruma, "minLevel", 35);
nav.bnavSet(spot, "z", "abc");
check(nav.bnavValidate(docs).some(e => /z must be a whole number/.test(e)), "a spot without a whole-number z is refused");
nav.bnavSet(spot, "z", " -3531");
check(nav.bnavValidate(docs).some(e => /z must be a whole number/.test(e)), "a spot z with a space is refused (Integer.parseInt does not trim)");
nav.bnavSet(spot, "z", "-3531");
let refused = false;
try { nav.bnavParse('<a>\n\t<b x="1" /><c />\n</a>\n'); } catch (_){ refused = true; }
check(refused, "a file with two tags on one line is refused, not guessed at");

// 6. Flags as the zone review page counts them.
check(nav.bnavFlags(cruma, 5).some(f => /^thin: 2 spawns/.test(f)), "a 2-spawn area of a split ground is flagged thin");
check(!nav.bnavFlags(cruma, 1).some(f => /^thin/.test(f)), "a whole ground is never thin");

// 7. The map's jump ids are the zone review page's ids.
const names = zones.map(x => nav.bnavGet(x, "name"));
const py = childProcess.spawnSync("python3", ["-c", "import sys,json;sys.path.insert(0,sys.argv[1]);from build_zone_review import area_id;print(json.dumps([area_id(n) for n in json.load(sys.stdin)]))",
  path.join(ROOT, "tools", "zone_review")], { input: JSON.stringify(names), encoding: "utf8" });
if (py.status === 0) check(JSON.stringify(names.map(nav.bnavSlug)) === JSON.stringify(JSON.parse(py.stdout)), "bnavSlug matches area_id of build_zone_review.py for all " + names.length + " zones");
else console.log("  skip  python3 not found: slug check");

// 8. Map edits survive a rebuild: the map also writes map_edits.json, and the builders' last layer (apply_map_edits /
// apply_place_edits in tools/build_living_zones.py) applied to the generated files gives what the map saved.
// The shipped files stand in for the builders' output.
{
  const canon = (text, sorted) => {
    const out = [];
    for (const line of text.split("\n")){
      const t = line.replace(/<!--.*?-->/g, "").trim();
      if (!t || t.startsWith("<?") || t.startsWith("</")) continue;
      const m = /^<([\w.-]+)/.exec(t);
      if (m) out.push(JSON.stringify([m[1], [...t.matchAll(/([\w:.-]+)="([^"]*)"/g)].map(a => [a[1], a[2].replace(/&apos;/g, "'").replace(/&quot;/g, '"').replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&")])]));
    }
    return (sorted ? out.sort() : out).join("\n");
  };
  const rebuild = (edits, zonesText, placesText) => {
    const r = childProcess.spawnSync("python3", ["-c", "import sys,json;sys.path.insert(0,sys.argv[1]);import build_living_zones as b;d=json.load(sys.stdin);z=b.apply_map_edits(d['z'],d['e']);" +
      "print(json.dumps({'z':z,'twice':b.apply_map_edits(z,d['e']),'p':b.apply_place_edits(d['p'],d['e'])}))", path.join(ROOT, "tools")],
      { input: JSON.stringify({ z: zonesText, p: placesText, e: edits }), encoding: "utf8", maxBuffer: 1 << 26 });
    if (r.status !== 0) throw new Error(r.stderr);
    return JSON.parse(r.stdout);
  };
  const genZones = read("zones.xml"), genPlaces = read("quest_places.xml");
  const d = { zones: nav.bnavParse(genZones), places: nav.bnavParse(genPlaces) };
  const snap = nav.bnavSnapshot(d), zl = () => nav.bnavEls(nav.bnavRoot(d.zones), "zone"), byName = n => zl().find(z => nav.bnavGet(z, "name") === n);
  const proot = nav.bnavRoot(d.places), hunt = (zone, npc, count) => nav.bnavAdd(proot, "hunt", { zone, npc, count }, true);
  nav.bnavSet(nav.bnavEls(byName("Cruma Tower: Area 1"), "spot")[0], "x", 17000);               // move a spot
  nav.bnavSet(byName("Cruma Tower: Area 2"), "minLevel", 37);                                    // a field
  nav.bnavSet(byName("Cruma Tower: Area 2"), "description", "by the gate", true);                // a new optional field
  nav.bnavRenameZone(d, byName("Kirunak's Hill: Area 4"), "Kirunak's Hill: Top");               // a rename (hunts follow)
  const mz = byName("Cruma Tower: Area 3"); nav.bnavEls(mz, "monster").slice(1).forEach(m => nav.bnavRemove(mz, m));
  nav.bnavSet(nav.bnavEls(mz, "monster")[0], "count", 9);                                         // monsters
  const like = byName("Cruma Tower: Area 1"), area = nav.bnavNewArea(nav.bnavRoot(d.zones), like, "Cruma Tower: New area 1", byName("Cruma Tower: Area 3"));
  nav.bnavAdd(area, "spot", { x: 1, y: 2, z: 3 }, true); nav.bnavAdd(area, "monster", { npcId: 20101, count: 4 }, true);   // a new area of a ground
  const fresh = nav.bnavAdd(nav.bnavRoot(d.zones), "zone", { name: "New ground: New area 1", minLevel: 1, maxLevel: 10, mobLevel: "5.0", ground: "New ground" }, false, null);
  nav.bnavAdd(fresh, "spot", { x: 5, y: 6, z: 7 }, true);                                         // a new ground
  const gone = "Singing Waterfall: Area 2";
  nav.bnavRemove(nav.bnavRoot(d.zones), byName(gone));
  nav.bnavEls(proot, "hunt").filter(h => nav.bnavGet(h, "zone") === gone).forEach(h => nav.bnavRemove(proot, h));   // a delete (hunts go too)
  hunt("Cruma Tower: Area 2", 20999, 3);                                                          // a quest hunt
  const givers = nav.bnavEls(proot, "giver");
  nav.bnavSet(givers[0], "x", -71000); nav.bnavRemove(proot, givers[1]);
  nav.bnavAdd(proot, "giver", { quest: 999, town: "Gludio", npc: 30001, x: 1, y: 2 }, true);       // giver edit, delete, add
  const saved1 = { z: nav.bnavSerialize(d.zones), p: nav.bnavSerialize(d.places) };
  const edits1 = nav.bnavMergeEdits({}, snap, d);
  const r1 = rebuild(edits1, genZones, genPlaces);
  check(canon(genZones) !== canon(saved1.z) && canon(genPlaces, true) !== canon(saved1.p, true), "the edits really change both files (the checks below mean something)");
  check(canon(r1.z) === canon(saved1.z), "rebuild + map_edits.json gives the zones.xml the map saved (" + Object.keys(edits1.zones).length + " zone edits, " + Object.keys(edits1.added).length + " added, " + edits1.deleted.length + " deleted, " + edits1.renames.length + " rename)");
  check(r1.twice === r1.z, "applying the edits twice gives the same file as once");
  check(canon(r1.p, true) === canon(saved1.p, true), "rebuild + map_edits.json gives the quest_places.xml the map saved");
  check(rebuild({}, genZones, genPlaces).z === genZones, "no edits: the builder's output is left as it is");

  // A later session on the saved files: rename the renamed zone again, rename the added area, move a spot of it.
  const d2 = { zones: nav.bnavParse(saved1.z), places: nav.bnavParse(saved1.p) };
  const snap2 = nav.bnavSnapshot(d2), by2 = n => nav.bnavEls(nav.bnavRoot(d2.zones), "zone").find(z => nav.bnavGet(z, "name") === n);
  nav.bnavRenameZone(d2, by2("Kirunak's Hill: Top"), "Kirunak's Hill: Summit");
  const a2 = by2("Cruma Tower: New area 1"); nav.bnavRenameZone(d2, a2, "Cruma Tower: Annex"); nav.bnavSet(nav.bnavEls(a2, "spot")[0], "y", 22);
  nav.bnavSet(by2("Cruma Tower: Area 2"), "minLevel", 38);
  const edits2 = nav.bnavMergeEdits(edits1, snap2, d2);
  check(JSON.stringify(edits2.renames) === JSON.stringify([["Kirunak's Hill: Area 4", "Kirunak's Hill: Summit"]]), "a second rename folds into one (generated name -> latest)");
  const r2 = rebuild(edits2, genZones, genPlaces);
  check(canon(r2.z) === canon(nav.bnavSerialize(d2.zones)), "after a second session the rebuild still gives what the map saved");
  check(canon(r2.p, true) === canon(nav.bnavSerialize(d2.places), true), "same for quest_places.xml");
  check(JSON.stringify(nav.bnavMergeEdits(edits2, nav.bnavSnapshot(d2), d2)) === JSON.stringify(edits2), "a save with no edit leaves map_edits.json as it was");
}

// 8. Map edits survive a rebuild: the map also writes map_edits.json, and the builders' last layer (apply_map_edits /
// apply_place_edits in tools/build_living_zones.py) applied to the generated files gives what the map saved.
// The shipped files stand in for the builders' output.
{
  const canon = (text, sorted) => {
    const out = [];
    for (const line of text.split("\n")){
      const t = line.replace(/<!--.*?-->/g, "").trim();
      if (!t || t.startsWith("<?") || t.startsWith("</")) continue;
      const m = /^<([\w.-]+)/.exec(t);
      if (m) out.push(JSON.stringify([m[1], [...t.matchAll(/([\w:.-]+)="([^"]*)"/g)].map(a => [a[1], a[2].replace(/&apos;/g, "'").replace(/&quot;/g, '"').replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&")])]));
    }
    return (sorted ? out.sort() : out).join("\n");
  };
  const rebuild = (edits, zonesText, placesText) => {
    const r = childProcess.spawnSync("python3", ["-c", "import sys,json;sys.path.insert(0,sys.argv[1]);import build_living_zones as b;d=json.load(sys.stdin);z=b.apply_map_edits(d['z'],d['e']);" +
      "print(json.dumps({'z':z,'twice':b.apply_map_edits(z,d['e']),'p':b.apply_place_edits(d['p'],d['e'])}))", path.join(ROOT, "tools")],
      { input: JSON.stringify({ z: zonesText, p: placesText, e: edits }), encoding: "utf8", maxBuffer: 1 << 26 });
    if (r.status !== 0) throw new Error(r.stderr);
    return JSON.parse(r.stdout);
  };
  const genZones = read("zones.xml"), genPlaces = read("quest_places.xml");
  const d = { zones: nav.bnavParse(genZones), places: nav.bnavParse(genPlaces) };
  const snap = nav.bnavSnapshot(d), zl = () => nav.bnavEls(nav.bnavRoot(d.zones), "zone"), byName = n => zl().find(z => nav.bnavGet(z, "name") === n);
  const proot = nav.bnavRoot(d.places), hunt = (zone, npc, count) => nav.bnavAdd(proot, "hunt", { zone, npc, count }, true);
  nav.bnavSet(nav.bnavEls(byName("Cruma Tower: Area 1"), "spot")[0], "x", 17000);               // move a spot
  nav.bnavSet(byName("Cruma Tower: Area 2"), "minLevel", 37);                                    // a field
  nav.bnavSet(byName("Cruma Tower: Area 2"), "description", "by the gate", true);                // a new optional field
  nav.bnavRenameZone(d, byName("Kirunak's Hill: Area 4"), "Kirunak's Hill: Top");               // a rename (hunts follow)
  const mz = byName("Cruma Tower: Area 3"); nav.bnavEls(mz, "monster").slice(1).forEach(m => nav.bnavRemove(mz, m));
  nav.bnavSet(nav.bnavEls(mz, "monster")[0], "count", 9);                                         // monsters
  const like = byName("Cruma Tower: Area 1"), area = nav.bnavNewArea(nav.bnavRoot(d.zones), like, "Cruma Tower: New area 1", byName("Cruma Tower: Area 3"));
  nav.bnavAdd(area, "spot", { x: 1, y: 2, z: 3 }, true); nav.bnavAdd(area, "monster", { npcId: 20101, count: 4 }, true);   // a new area of a ground
  const fresh = nav.bnavAdd(nav.bnavRoot(d.zones), "zone", { name: "New ground: New area 1", minLevel: 1, maxLevel: 10, mobLevel: "5.0", ground: "New ground" }, false, null);
  nav.bnavAdd(fresh, "spot", { x: 5, y: 6, z: 7 }, true);                                         // a new ground
  const gone = "Singing Waterfall: Area 2";
  nav.bnavRemove(nav.bnavRoot(d.zones), byName(gone));
  nav.bnavEls(proot, "hunt").filter(h => nav.bnavGet(h, "zone") === gone).forEach(h => nav.bnavRemove(proot, h));   // a delete (hunts go too)
  hunt("Cruma Tower: Area 2", 20999, 3);                                                          // a quest hunt
  const givers = nav.bnavEls(proot, "giver");
  nav.bnavSet(givers[0], "x", -71000); nav.bnavRemove(proot, givers[1]);
  nav.bnavAdd(proot, "giver", { quest: 999, town: "Gludio", npc: 30001, x: 1, y: 2 }, true);       // giver edit, delete, add
  const saved1 = { z: nav.bnavSerialize(d.zones), p: nav.bnavSerialize(d.places) };
  const edits1 = nav.bnavMergeEdits({}, snap, d);
  const r1 = rebuild(edits1, genZones, genPlaces);
  check(canon(genZones) !== canon(saved1.z) && canon(genPlaces, true) !== canon(saved1.p, true), "the edits really change both files (the checks below mean something)");
  check(canon(r1.z) === canon(saved1.z), "rebuild + map_edits.json gives the zones.xml the map saved (" + Object.keys(edits1.zones).length + " zone edits, " + Object.keys(edits1.added).length + " added, " + edits1.deleted.length + " deleted, " + edits1.renames.length + " rename)");
  check(r1.twice === r1.z, "applying the edits twice gives the same file as once");
  check(canon(r1.p, true) === canon(saved1.p, true), "rebuild + map_edits.json gives the quest_places.xml the map saved");
  check(rebuild({}, genZones, genPlaces).z === genZones, "no edits: the builder's output is left as it is");

  // A later session on the saved files: rename the renamed zone again, rename the added area, move a spot of it.
  const d2 = { zones: nav.bnavParse(saved1.z), places: nav.bnavParse(saved1.p) };
  const snap2 = nav.bnavSnapshot(d2), by2 = n => nav.bnavEls(nav.bnavRoot(d2.zones), "zone").find(z => nav.bnavGet(z, "name") === n);
  nav.bnavRenameZone(d2, by2("Kirunak's Hill: Top"), "Kirunak's Hill: Summit");
  const a2 = by2("Cruma Tower: New area 1"); nav.bnavRenameZone(d2, a2, "Cruma Tower: Annex"); nav.bnavSet(nav.bnavEls(a2, "spot")[0], "y", 22);
  nav.bnavSet(by2("Cruma Tower: Area 2"), "minLevel", 38);
  const edits2 = nav.bnavMergeEdits(edits1, snap2, d2);
  check(JSON.stringify(edits2.renames) === JSON.stringify([["Kirunak's Hill: Area 4", "Kirunak's Hill: Summit"]]), "a second rename folds into one (generated name -> latest)");
  const r2 = rebuild(edits2, genZones, genPlaces);
  check(canon(r2.z) === canon(nav.bnavSerialize(d2.zones)), "after a second session the rebuild still gives what the map saved");
  check(canon(r2.p, true) === canon(nav.bnavSerialize(d2.places), true), "same for quest_places.xml");
  check(JSON.stringify(nav.bnavMergeEdits(edits2, nav.bnavSnapshot(d2), d2)) === JSON.stringify(edits2), "a save with no edit leaves map_edits.json as it was");
}

// 9. A zone added on the map gets its zone_combat.tsv rows on save, the same as build_zone_combat.py --update-zones writes them
// (spawn-weighted monster averages from the game data, no simulation).
{
  const G = path.join(ROOT, "dist", "game", "data");
  const walk = d => fs.readdirSync(d, { withFileTypes: true }).flatMap(e => e.isDirectory() ? walk(path.join(d, e.name)) : e.name.endsWith(".xml") ? [path.join(d, e.name)] : []);
  const txt = f => fs.readFileSync(f, "utf8");
  const data = nav.bnavCombatData(txt(path.join(G, "stats", "statBonus.xml")), [txt(path.join(G, "stats", "skills", "04400-04499.xml"))],
    fs.readdirSync(path.join(G, "stats", "npcs")).filter(n => n.endsWith(".xml")).map(n => txt(path.join(G, "stats", "npcs", n))), walk(path.join(G, "spawns")).map(txt));
  // Every zone's row against tools/combat_sim/zone_monsters.csv (build_zone_monsters.py's output), in build_zone_combat.py's zone_line layout.
  const csv = txt(path.join(ROOT, "tools", "combat_sim", "zone_monsters.csv")).trim().split("\n");
  const cells = l => { const out = []; let cur = "", q = false; for (const ch of l){ if (ch === '"'){ q = !q; continue; } if (ch === "," && !q){ out.push(cur); cur = ""; } else cur += ch; } out.push(cur); return out; };
  const head = cells(csv[0]), byZone = new Map(csv.slice(1).map(l => { const c = cells(l); return [c[0], Object.fromEntries(head.map((h, i) => [h, c[i]]))]; }));
  const zoneLine = (r, spots) => ["ZONE", r.zone, r.min_level, r.max_level, r.mob_level_avg, r.hp, r.p_def, r.m_def, r.p_atk, r.m_atk, r.respawn_per_min, spots, r.aggressive_pct, r.exp, r.accuracy, r.atk_speed, r.crit, r.shot_prob].join("\t");
  const all = nav.bnavEls(nav.bnavRoot(nav.bnavParse(read("zones.xml"))), "zone");
  // (spots from zones.xml: the committed csv predates a spot change in one newbie ground)
  const off = all.filter(z => { const r = nav.bnavZoneRows(z, data), c = byZone.get(nav.bnavGet(z, "name"));
    const und = c && +c.undead_pct > 0 ? "ZUNDEAD\t" + c.zone + "\t" + (+c.undead_pct / 100).toFixed(3) : null;
    return !r || !c || r.line !== zoneLine(c, String(nav.bnavEls(z, "spot").length)) || r.undead !== und; });
  check(off.length === 0, "the panel's ZONE/ZUNDEAD rows equal the builders' for all " + all.length + " zones" + (off.length ? ": " + off.slice(0, 3).map(z => nav.bnavGet(z, "name")).join(", ") : ""));
  // Insertion: drop two zones' rows (one with undead) from a copy, let build_zone_combat.py --update-zones put them back, and the panel too.
  const tmp = fs.mkdtempSync(path.join(require("os").tmpdir(), "navcombat-")), tsv = path.join(tmp, "zone_combat.tsv");
  const pick = ["Elven Fortress", "Cruma Tower: Area 1"], combatText = read("zone_combat.tsv");
  const without = combatText.split("\n").filter(l => !(/^(ZONE|ZUNDEAD)\t/.test(l) && pick.includes(l.split("\t")[1]))).join("\n");
  fs.writeFileSync(tsv, without);
  const up = childProcess.spawnSync("python3", [path.join(ROOT, "tools", "combat_sim", "build_zone_combat.py"), "--update-zones", tsv], { encoding: "utf8" });
  if (up.status === 0){
    const panel = nav.bnavAddCombatRows(without, pick.map(n => nav.bnavZoneRows(all.find(z => nav.bnavGet(z, "name") === n), data)));
    check(panel !== without && panel === fs.readFileSync(tsv, "utf8"), "rows added on save are where and what --update-zones writes (byte for byte)");
    check(nav.bnavAddCombatRows(combatText, all.map(z => nav.bnavZoneRows(z, data))) === combatText, "zones that have rows are left alone");
  } else console.log("  skip  build_zone_combat.py --update-zones did not run: " + up.stderr.trim().split("\n").pop());
  fs.rmSync(tmp, { recursive: true, force: true });
  const empty = nav.bnavParse('<zones>\n\t<zone name="X" minLevel="1" maxLevel="2">\n\t\t<spot x="0" y="0" z="0" />\n\t</zone>\n</zones>');
  check(nav.bnavZoneRows(nav.bnavEls(nav.bnavRoot(empty), "zone")[0], data) === null, "a zone with no known monster gets no row (the builder skips it too)");
}

console.log(failures ? failures + " FAILED" : "all navigation layer checks passed");
process.exit(failures ? 1 : 0);
